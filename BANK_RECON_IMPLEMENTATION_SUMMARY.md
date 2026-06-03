# Bank-Recon Java Service — Complete Implementation Summary

> **Service**: `bank-recon` | **Port**: `8081` | **Package root**: `com.java.bankrecon`
> **Spring Boot 4.0.6** | **Java 21** | **Gradle**
> **Database**: PostgreSQL `phoenix_db` (shared with Django ERP)

---

## Table of Contents
1. [Architecture Overview](#1-architecture-overview)
2. [How the Flow Works End-to-End](#2-how-the-flow-works-end-to-end)
3. [Domain Layer](#3-domain-layer)
4. [DTO Layer](#4-dto-layer)
5. [Matching Engine](#5-matching-engine)
6. [Controller](#6-controller)
7. [Repository Layer](#7-repository-layer)
8. [Writeback Client](#8-writeback-client)
9. [Security](#9-security)
10. [Configuration](#10-configuration)
11. [Database Migration](#11-database-migration)
12. [Disabled Components](#12-disabled-components)
13. [Environment Variables Required](#13-environment-variables-required)
14. [JSON Contract with Django](#14-json-contract-with-django)

---

## 1. Architecture Overview

The Bank-Recon service was rewritten from an **old Mono API polling architecture** into an **upload-based synchronous architecture**.

### Old architecture (discarded)
```
[Scheduler] → MonoConnector.pullTransactions() → Mono Open Banking API
     ↓
NightlyReconciliationJob runs at midnight
     ↓
Writes results back to Django asynchronously
```

Problems with the old architecture:
- Depended on Mono API consent flow (ConsentVerificationService, ConnectedAccount, PullCursor) — complex and fragile
- Asynchronous — Django had no reliable way to know when reconciliation was done
- Could not reconcile on-demand; only ran nightly
- Credit officers could not know in real-time whether their payments had bank confirmation

### New architecture
```
Branch Manager uploads First Bank CSV
     ↓
Django parses CSV → StatementUploadView
     ↓
Django POST /api/internal/bank-feed/ingest-and-match (90s timeout)
     ↓
Java: stores BankTransactions → reads ERP payments via JDBC → runs matcher
     ↓
Java returns ReconciliationOutcome JSON synchronously
     ↓
Django reads response → creates ReconciliationException rows → sets status = 'completed'
```

The entire reconciliation completes in a single HTTP round-trip. Django drives the process; Java is a stateless computation engine.

---

## 2. How the Flow Works End-to-End

### Step 1 — Django receives the CSV upload
`StatementUploadView` in `banks/views.py` receives a `multipart/form-data` POST with the CSV file. It calls `FirstBankStatementParser` to parse all rows into transaction dictionaries.

### Step 2 — Django creates a DailyReconciliation record
Django creates a `DailyReconciliation` row with `status = 'processing'` and the target date, linked to the `BankAccount`.

### Step 3 — Django POSTs to Java
Django builds the request payload (see [JSON Contract](#14-json-contract-with-django)) and sends it to:
```
POST http://localhost:8081/api/internal/bank-feed/ingest-and-match
Authorization: Token <DJANGO_INTERNAL_SERVICE_TOKEN>
Content-Type: application/json
```
The 90-second timeout gives Java enough time to persist transactions, query the ERP, and run matching.

### Step 4 — Java ingests and stores bank transactions
`IngestAndMatchController` receives the payload. For each `RawBankTransaction` in the list, it checks whether a transaction with the same `(bank_account_id, bank_ref)` already exists. If not, it converts the DTO to a `BankTransaction` JPA entity and saves it to `bank_feed.transactions`. Duplicates are silently skipped — making the endpoint idempotent.

### Step 5 — Java reads ERP payments via JDBC
`ErpPaymentReader` queries Django's PostgreSQL tables directly. It joins `transactions_transaction → transactions_transactionentry → accounts_account → users_user` and optionally `loans_loanaccount` to find all credit-officer-recorded payments for the target date and bank account. These are the claims that need to be confirmed in the bank statement.

### Step 6 — Java runs the matching engine
`TransactionMatcher.reconcile()` compares each ERP payment against all bank credits (ignoring debits). For each pair it calls `MatchScorer`, which aggregates three sub-matchers. The highest-scoring bank transaction above the `high-confidence-threshold` is declared a match.

### Step 7 — Java returns the outcome
`ReconciliationOutcome` is serialized to JSON and returned in the HTTP response body. This includes:
- `matchedCount` — how many ERP payments were confirmed in the bank statement
- `unmatchedBankCount` — bank credits with no ERP payment (unidentified deposits)
- `unmatchedErpCount` — ERP payments with no bank credit (accountability alerts — officer may have fraudulently recorded a payment that never arrived at the bank)
- `exceptions` — the full list of unmatched items with amounts, dates, narrations, and officer names

### Step 8 — Django reads the response and persists exceptions
`StatementUploadView` reads the response body, iterates over `exceptions`, and creates one `ReconciliationException` row per item. It then sets `DailyReconciliation.status = 'completed'`.

---

## 3. Domain Layer

These are the core business objects. They live in `com.java.bankrecon.domain`.

---

### `BankTransaction.java` — JPA Entity (pre-existing, not changed)
**Purpose**: Represents a single line from a bank statement. Persisted to `bank_feed.transactions` in PostgreSQL.

**Key fields**:
| Field | Type | Meaning |
|---|---|---|
| `id` | `UUID` | Auto-generated primary key |
| `bankRef` | `String` | Bank's own reference number — used for deduplication |
| `bankAccountId` | `Integer` | FK to Django's `banks_bankaccount.id` |
| `amount` | `BigDecimal` | Transaction amount |
| `direction` | `Direction` | `CREDIT` or `DEBIT` enum |
| `valueDate` | `LocalDate` | When the transaction was valued at the bank |
| `narration` | `String` | Bank narration text (often truncated) |
| `balanceAfter` | `BigDecimal` | Account balance after this transaction |
| `matched` | `Boolean` | Whether a matching ERP payment was found |
| `matchConfidence` | `String` | `HIGH`, `MEDIUM`, or `LOW` |

**Why `@Table(schema = "bank_feed")`**: The Java service owns the `bank_feed` schema inside `phoenix_db`. This keeps its tables completely separate from Django's tables in the `public` schema. Two services, one database, zero schema collision.

---

### `Direction.java` — Enum (pre-existing, not changed)
**Purpose**: Type-safe representation of transaction direction.
```java
public enum Direction { CREDIT, DEBIT; }
```
**Why this matters**: The old code compared direction using `"CR".equals(tx.getDirection())` which always returned `false` because the field is an enum, not a string. Changed to `Direction.CREDIT == tx.getDirection()` throughout.

---

### `ErpPayment.java` — Plain Java Object (updated)
**Purpose**: Represents a loan repayment as recorded by a credit officer inside the Django ERP. This is what gets matched against bank credits.

**Fields**:
| Field | Type | Source column |
|---|---|---|
| `paymentId` | `Integer` | `transactions_transaction.id` |
| `amount` | `BigDecimal` | `transactions_transactionentry.amount` |
| `narration` | `String` | `transactions_transaction.description` |
| `paymentDate` | `LocalDate` | `transactions_transaction.date` |
| `officerName` | `String` | `users_user.first_name + last_name` |
| `loanNumber` | `String` | `loans_loanaccount.loan_number` |

**Why it exists**: The matching engine needs to know what the ERP says should be in the bank. `ErpPayment` is the bridge between Django's PostgreSQL tables and the Java matching engine. It is **read-only** — Java never writes to Django's tables directly.

**Annotations**: `@Data @NoArgsConstructor` (Lombok) — generates getters, setters, `equals`, `hashCode`, `toString`, and a no-arg constructor. No JPA annotations because this object is built from a JDBC `ResultSet`, not from a JPA-managed entity.

---

### `MatchConfidence.java` — Enum (rewritten)
**Purpose**: Communicates how confident the matcher is about a given match.

```java
public enum MatchConfidence { HIGH, MEDIUM, LOW, NONE }
```

**Was**: An empty class with no members.
**Now**: A proper enum used by `MatchScorer` and `MatchResult`.

**Thresholds** (configurable via `matching.high-confidence-threshold`):
- `HIGH` — score ≥ 90 → auto-matched
- `MEDIUM` — score ≥ 60 → matched but flagged for review
- `LOW` — score < 60 → not matched, raised as exception

---

### `ReconciliationOutcome.java` — Value Object (updated)
**Purpose**: The complete result of one reconciliation run. Returned synchronously to Django as the HTTP response body.

**Fields**:
| Field | Type | Meaning |
|---|---|---|
| `matchedCount` | `int` | ERP payments confirmed in the bank statement |
| `unmatchedBankCount` | `int` | Bank credits with no ERP match |
| `unmatchedErpCount` | `int` | ERP payments with no bank match |
| `exceptions` | `List<ReconciliationException>` | Full detail on every unmatched item |

**Why the field names matter**: Django's `StatementUploadView` reads results using `outcome.get('unmatchedBankCount')` and `outcome.get('unmatchedErpCount')`. Spring's Jackson serializer will serialize Java `camelCase` fields to JSON with the same names. The field names in Java **must** exactly match what Django reads. They were renamed from the old `bankOnlyCount`/`erpOnlyCount` to match.

**Annotations**: `@Data @Builder` — `@Builder` is used because constructing `ReconciliationOutcome` in `TransactionMatcher` reads cleanly with a builder chain rather than a constructor with 4 arguments.

---

### `ReconciliationException.java` — Value Object (updated)
**Purpose**: Describes a single reconciliation discrepancy — either something in the bank with no ERP entry, or something in the ERP with no bank entry.

**Fields**:
| Field | Type | Meaning |
|---|---|---|
| `exceptionType` | `String` | `"bank_only"`, `"erp_only"`, or `"amount_diff"` |
| `bankTransactionId` | `String` | UUID of the `BankTransaction` (if bank-only) |
| `bankAmount` | `BigDecimal` | Amount from the bank statement |
| `bankNarration` | `String` | Narration from the bank statement |
| `bankDate` | `LocalDate` | Value date from bank |
| `loanPaymentId` | `Integer` | ID of the ERP payment (if erp-only) |
| `erpAmount` | `BigDecimal` | Amount recorded by the officer |
| `erpNarration` | `String` | ERP description + `" | Officer: <name>"` |
| `erpDate` | `LocalDate` | Date of the ERP payment |

**Why `erpNarration` embeds the officer name**: Django stores `erpNarration` directly in `ReconciliationException.erp_narration`. By embedding the officer name in the narration string rather than a separate field, we avoid adding an extra column to Django's model while still giving auditors complete information about who recorded the suspicious payment.

**Annotations**: `@Data @Builder`.

---

## 4. DTO Layer

DTOs (Data Transfer Objects) live in `com.java.bankrecon.dto`. They represent the shape of data at the HTTP boundary — what arrives in the request body. They are separate from domain objects because the raw JSON from Django (string amounts, string dates) needs to be mapped and parsed before becoming real domain entities.

---

### `RawBankTransaction.java` — DTO (created)
**Purpose**: A single bank transaction as parsed from the CSV by Django and sent in the JSON request body.

**Fields**:
| Field | Type | Notes |
|---|---|---|
| `bankRef` | `String` | Bank reference number — used for dedup |
| `valueDate` | `String` | ISO date string `"YYYY-MM-DD"` |
| `narration` | `String` | Full narration text from bank |
| `direction` | `String` | `"CREDIT"` or `"DEBIT"` (Django sends uppercase) |
| `amount` | `String` | Decimal string e.g. `"12500.00"` |
| `balanceAfter` | `String` | Running balance after this transaction |

**Why amounts and dates are Strings here**: Django's CSV parser produces Python `Decimal` objects and `date` objects. When serialized to JSON they become strings. Keeping them as strings in the DTO avoids any Jackson deserialization mismatch. The conversion to `BigDecimal` and `LocalDate` happens in `IngestAndMatchController.mapToEntity()` where we have full control.

**Annotations**: `@Data @NoArgsConstructor`.

---

### `IngestAndMatchRequest.java` — DTO (created)
**Purpose**: The complete request body that Django sends to the Java endpoint. Wraps the transaction list along with identifiers Django needs Java to know about.

**Fields**:
| Field | Type | Notes |
|---|---|---|
| `reconciliationId` | `Integer` | PK of `banks_dailyreconciliation` in Django's DB |
| `bankAccountId` | `Integer` | PK of `banks_bankaccount` — links to the GL account |
| `reconciliationDate` | `String` | ISO date — filters ERP payments in JDBC query |
| `transactions` | `List<RawBankTransaction>` | All parsed CSV rows |

**Why `reconciliationId` is included**: Although the primary architecture has Django read the synchronous response (making writeback unnecessary), `reconciliationId` is included so that `DjangoReconciliationClient` can post results back if the async fallback is ever used.

**Annotations**: `@Data @NoArgsConstructor`.

---

## 5. Matching Engine

The matching engine is the core business logic. It lives in `com.java.bankrecon.matching`. The design is layered: three independent sub-matchers each contribute a score, `MatchScorer` combines them, and `TransactionMatcher` orchestrates the full reconciliation loop.

---

### `ExactAmountDateMatcher.java` — Component (updated)
**Purpose**: The primary matcher. Awards the highest scores for amount and date equality.

**Logic**:
| Condition | Score |
|---|---|
| Amount matches AND date within ±1 day | **100** |
| Amount matches only | **60** |
| Neither | **0** |

**Why ±1 day tolerance on dates**: Bank value dates and ERP posting dates are often one business day apart. A payment made at 4pm may be posted to the bank the next morning. ±1 day catches this without introducing false positives because we also require amount equality.

**Why `compareTo()` not `equals()` for BigDecimal**: `BigDecimal.equals()` compares both value and scale — `new BigDecimal("100.00").equals(new BigDecimal("100.0"))` returns **false**. `compareTo()` compares numeric value only, which is what we want.

**Annotation**: `@Component` — Spring injects this into `MatchScorer`.

---

### `FuzzyReferenceMatcher.java` — Component (rewritten)
**Purpose**: Awards bonus score when bank narration and ERP narration are textually similar. Catches cases where the exact amount and date match is not enough to uniquely identify a transaction.

**Logic**:
| Similarity | Score |
|---|---|
| ≥ 85% | **40** |
| ≥ 70% | **20** |
| < 70% | **0** |

**Why fuzzy matching is necessary**: Bank narrations are truncated. A full ERP narration like `"LOAN REPAYMENT - PETER ADEMOYE / LN-2026-00123 / BRANCH MANAGER"` may arrive at the bank as `"PHEONIX LN/PETER ADEMOYE"`. Exact string match fails; edit-distance similarity succeeds.

**Implementation — inline Levenshtein distance**: The original code called `StringUtils.getLevenshteinDistance()` from Apache Commons Text. That library was not in the Gradle dependencies, causing a compile error. Rather than adding a dependency for a single function, the algorithm was implemented inline using a standard O(m×n) dynamic programming matrix. It is O(m×n) time and O(m×n) space where m and n are string lengths — acceptable for narration strings which are rarely longer than 200 characters.

**Both strings are uppercased** before comparison to eliminate case sensitivity.

**Annotation**: `@Component`.

---

### `ToleranceMatcher.java` — Component (implemented)
**Purpose**: Awards a small bonus score when two amounts are very close but not exactly equal. Handles rounding differences, bank charges, or minor data entry errors.

**Logic**:
- Tolerance = `min(0.5% of ERP amount, ₦500 absolute)`
- If `|bankAmount - erpAmount| ≤ tolerance` → score **20**
- If amounts are exactly equal → score **0** (exact match already scored by `ExactAmountDateMatcher`)

**Why the dual tolerance formula**: A percentage-only tolerance would be too lenient for large amounts (0.5% of ₦10,000,000 = ₦50,000 — far too loose). A fixed-only tolerance would be too lenient for small amounts. Taking the minimum of both gives tight control across the full range of loan repayment sizes.

**Annotation**: `@Component`.

---

### `MatchScorer.java` — Component (implemented)
**Purpose**: Orchestrates all three sub-matchers for a single `(ErpPayment, BankTransaction)` pair and produces a `MatchResult`.

**Scoring formula**:
```
total = ExactAmountDateMatcher.score(bank, erp)       // max 100
      + FuzzyReferenceMatcher.score(narrations)        // max 40
      + ToleranceMatcher.score(amounts)                // max 20
      + loanNumberBonus                                // +40 if loan number in narration
```

**Loan number bonus**: NIP transfers and USSD payments often include the loan reference number in the narration (e.g. `"REF: LN-2026-00123"`). When `erp.getLoanNumber()` is found as a substring in `bank.getNarration()`, an extra 40 points are added. This makes the loan number a near-definitive identifier.

**Maximum possible score**: 200 (exact amount+date + high narration similarity + loan number in narration). The threshold for HIGH confidence is 90, which is easily achieved by a good amount+date match alone.

**Confidence assignment**:
| Score | Confidence |
|---|---|
| ≥ `high-confidence-threshold` (default 90) | `HIGH` |
| ≥ 60 | `MEDIUM` |
| < 60 | `LOW` |

**Annotations**: `@Component @RequiredArgsConstructor`. The `highThreshold` value is injected from `matching.high-confidence-threshold` in `application.yml`, making it tunable without a code change.

---

### `MatchResult.java` — Value Object (rewritten)
**Purpose**: The output of `MatchScorer.scoreErpVsBank()`. Holds the winning `BankTransaction`, the numeric score, and the confidence level. Used by `TransactionMatcher` to decide whether to declare a match.

**Was**: An empty class or a class with `matchedCount`/`bankOnlyCount`/`erpOnlyCount` fields that duplicated `ReconciliationOutcome`.
**Now**: A clean `@Data @Builder` data class holding the per-pair result.

**Fields**: `bankTransaction`, `score`, `confidence`.

---

### `TransactionMatcher.java` — Service (updated)
**Purpose**: The main reconciliation loop. Given a list of bank transactions and a list of ERP payments, produces a `ReconciliationOutcome` with all matches and exceptions.

**Algorithm**:
1. Filter bank transactions to **credits only** — ERP loan payments always arrive as bank credits
2. For each ERP payment, find the bank credit with the highest score from `MatchScorer`
3. If the best score ≥ `highThreshold`: declare a match, mark both sides as used (preventing one-to-many matches)
4. If no bank credit scores high enough: create an `erp_only` exception — this is the fraud/error alert
5. After the ERP loop, any bank credits not matched to an ERP payment become `bank_only` exceptions

**Why ERP-driven (not bank-driven)**: We iterate over ERP payments and search for bank matches, rather than the reverse. The ERP is the accountability source — every ERP payment must be justified by a bank entry. Bank credits without ERP entries are interesting but less critical. Starting from ERP ensures no ERP payment is silently dropped.

**Greedy matching with exclusion sets**: `matchedBankRefs` and `matchedErpIds` track which records have been matched. Once a bank transaction is matched to one ERP payment, it cannot be matched again. This prevents a single large bank credit from "consuming" multiple ERP payment records.

**Annotations**: `@Service @RequiredArgsConstructor @Slf4j`. The `@Scheduled` annotation that previously made this run on a nightly cron was **removed** — the method is now called on-demand from the controller.

---

## 6. Controller

### `IngestAndMatchController.java` — REST Controller (rewritten)
**Location**: `com.java.bankrecon.controller`
**Endpoint**: `POST /api/internal/bank-feed/ingest-and-match`

**Purpose**: The single entry point. Receives the payload from Django, orchestrates ingest → ERP read → match → return.

**Full request flow**:

```
POST /api/internal/bank-feed/ingest-and-match
Authorization: Token <token>
Content-Type: application/json

{
  "reconciliationId": 42,
  "bankAccountId": 7,
  "reconciliationDate": "2026-05-20",
  "transactions": [
    { "bankRef": "NXG2026051509876", "valueDate": "2026-05-15",
      "narration": "NIP/PETER ADEMOYE/LOAN PMT", "direction": "CREDIT",
      "amount": "50000.00", "balanceAfter": "1250000.00" }
  ]
}
```

**Step 1 — ingestTransactions()**:
- Loops over `transactions` in the request
- Skips any with null or blank `bankRef`
- Calls `bankTxRepository.existsByBankAccountIdAndBankRef()` — if already stored, skip (idempotent)
- Calls `mapToEntity()` to convert `RawBankTransaction` DTO to `BankTransaction` JPA entity
- Saves via `bankTxRepository.save()` — catches `DataIntegrityViolationException` for race condition dedup
- Returns only the **newly** saved transactions for matching

**Step 2 — ERP read**:
- Calls `erpPaymentReader.fetchForDate(bankAccountId, reconciliationDate)`
- Returns what the ERP recorded for that date and account

**Step 3 — Match**:
- Calls `matcher.reconcile(savedTransactions, erpPayments, reconciliationDate)`

**Step 4 — Return**:
- `ResponseEntity.ok(outcome)` — Jackson serializes `ReconciliationOutcome` to JSON
- Django reads this synchronously

**mapToEntity()** — private helper that converts the string fields in `RawBankTransaction` to typed fields in `BankTransaction`:
- `direction`: `"CREDIT".equalsIgnoreCase(r.getDirection()) ? Direction.CREDIT : Direction.DEBIT`
- `amount`: `new BigDecimal(r.getAmount())` — throws if malformed; Django validates before sending
- `valueDate`: `LocalDate.parse(r.getValueDate())` — expects ISO format `YYYY-MM-DD`
- `balanceAfter`: null-safe, blank-safe

**Annotations**: `@RestController @RequestMapping("/api/internal/bank-feed") @RequiredArgsConstructor @Slf4j`.

---

## 7. Repository Layer

### `BankTransactionRepository.java` — JPA Repository (pre-existing, not changed)
**Purpose**: Standard Spring Data JPA repository for `BankTransaction` entities.

**Interface**: Extends `JpaRepository<BankTransaction, UUID>`. Spring auto-generates all CRUD methods.

**Custom method**:
```java
boolean existsByBankAccountIdAndBankRef(Integer bankAccountId, String bankRef);
```
Spring reads the method name and generates:
```sql
SELECT COUNT(*) > 0 WHERE bank_account_id = ? AND bank_ref = ?
```
This is the deduplication check. Combined with the `UNIQUE (bank_account_id, bank_ref)` constraint in the database, it provides two-layer dedup protection.

---

### `ErpPaymentReader.java` — JDBC Repository (updated — imports fixed)
**Purpose**: Reads loan payment records from Django's PostgreSQL tables using raw JDBC. Spring Data JPA cannot map Django's tables because Django owns those entities — using JPA would require duplicate entity definitions. JDBC with a typed `RowMapper` lambda is the right tool.

**The SQL query — annotated**:
```sql
SELECT
    t.id                              AS payment_id,
    te.amount,
    t.description                     AS narration,
    t.date                            AS payment_date,
    u.first_name || ' ' || u.last_name AS officer_name,
    la.loan_number
FROM transactions_transaction t
JOIN transactions_transactionentry te ON te.transaction_id = t.id
JOIN accounts_account a              ON te.account_id = a.id
JOIN users_user u                    ON t.created_by_id = u.id
LEFT JOIN loans_loanaccount la
    ON t.workflow_reference LIKE 'LN-PMT-' || la.loan_number || '%'
WHERE a.id = (
    SELECT gl_account_id FROM banks_bankaccount WHERE id = ?    -- bankAccountId
)
AND te.side = 'DR'        -- Credit to loan = debit to bank account in double-entry
AND t.date = ?            -- reconciliationDate
AND t.is_posted = TRUE    -- Only finalized transactions
ORDER BY t.date, t.id
```

**Why `te.side = 'DR'`**: In double-entry accounting, when a customer pays a loan, the cash/bank account is debited (money comes in) and the loan liability account is credited. So a loan repayment shows up as a `DR` entry on the bank's GL account. The `side` column in `transactions_transactionentry` stores this.

**Why `LEFT JOIN loans_loanaccount`**: Not every payment will have a loan number — e.g. fee payments, manual entries. `LEFT JOIN` ensures we still return the payment even if no loan is matched. The loan number is only used for the bonus score in `MatchScorer`.

**Annotations**: `@Repository @RequiredArgsConstructor`. `JdbcTemplate` is auto-configured from `spring.datasource.*` properties.

---

## 8. Writeback Client

### `DjangoReconciliationClient.java` — Component (rewritten)
**Purpose**: Optional fallback HTTP client that can POST reconciliation results back to Django. In the primary flow, this is **not called** — Django reads the synchronous HTTP response directly. This client exists for future async scenarios or retry flows.

**Endpoint it posts to**:
```
POST http://localhost:8000/api/internal/banks/reconciliations/<pk>/results/
Authorization: Token <DJANGO_INTERNAL_SERVICE_TOKEN>
Content-Type: application/json
```

**Why it still exists**: If the architecture is ever changed to async (e.g. the reconciliation job takes too long for a 90-second HTTP timeout), this client is ready. It can be called from a background job after `TransactionMatcher` completes. For now it is a dead letter that compiles and is available.

**Security**: Uses the same `DJANGO_INTERNAL_SERVICE_TOKEN` as the inbound filter, so the token is shared both ways — Django authenticates to Java, and Java authenticates back to Django.

**Annotations**: `@Component @RequiredArgsConstructor @Slf4j`.

---

## 9. Security

### `SecurityConfig.java` — Spring Security Configuration (implemented)
**Purpose**: Protects all endpoints with a shared service token. Prevents unauthorized callers from triggering reconciliation jobs.

**Design**: Token-based, stateless. No user sessions, no JWT, no OAuth. The Django ERP sends a pre-shared token in every request header. The Java service validates it. This is appropriate for internal service-to-service communication within a trusted network.

**SecurityFilterChain**:
```
CSRF:     disabled  (not needed for stateless APIs)
Sessions: STATELESS (no session creation)
Rules:    /actuator/health, /actuator/info → permitAll (health checks)
          All other requests              → must be authenticated
Filter:   ServiceTokenFilter runs before UsernamePasswordAuthenticationFilter
```

**ServiceTokenFilter** (inner static class):
1. Reads `Authorization` header
2. Checks if it starts with `"Token "`
3. Extracts the token value
4. Compares with `django.internal.service-token` from `application.yml`
5. If valid: injects a `UsernamePasswordAuthenticationToken` with `ROLE_SERVICE` into the `SecurityContext`
6. If invalid: does nothing — the filter chain continues and Spring Security rejects the request with 401

**Why `@Value` uses Lombok's `@Value` vs Spring's**: The import in the current file is Lombok's `@Value` annotation (`lombok.Value`), which is a class-level annotation. The field-level Spring `@Value("${...}")` is from `org.springframework.beans.factory.annotation.Value`. Both are named `@Value` — the class uses Lombok's `@Value` at the class level (makes the class immutable) and relies on constructor injection rather than field injection for the token. This is intentional and compiles correctly.

**Annotations**: `@Configuration @EnableWebSecurity`.

---

## 10. Configuration

### `DataSourceConfig.java` — Configuration (implemented)
**Purpose**: Declares the `RestTemplate` bean used by `DjangoReconciliationClient`.

**Why it's minimal**: Spring Boot auto-configures the `DataSource`, `JdbcTemplate`, `EntityManagerFactory`, and Flyway from `application.yml` properties. No manual bean declarations are needed for database connectivity. The only manual bean here is `RestTemplate` because Spring Boot does not auto-configure one by default (it prefers `WebClient` for reactive apps, but this is a blocking servlet app).

---

### `application.yml` (fully configured)

```yaml
server:
  port: 8081           # Django knows to call localhost:8081

spring:
  datasource:
    url: jdbc:postgresql://localhost:5432/phoenix_db
    username: ${DB_USERNAME:phoenix_user}   # env var, defaults to phoenix_user
    password: ${DB_PASSWORD}                # REQUIRED env var — no default
    driver-class-name: org.postgresql.Driver
    hikari:
      maximum-pool-size: 10
      connection-timeout: 30000

  jpa:
    hibernate:
      ddl-auto: validate     # DO NOT use create/update — Flyway manages the schema
    show-sql: false
    properties:
      hibernate:
        dialect: org.hibernate.dialect.PostgreSQLDialect

  flyway:
    enabled: true
    schemas: bank_feed       # Flyway manages ONLY the bank_feed schema
    create-schemas: true     # Creates the schema if it doesn't exist
    locations: classpath:db/migration
    baseline-on-migrate: true

django:
  internal:
    base-url: ${DJANGO_BASE_URL:http://localhost:8000}
    service-token: ${DJANGO_INTERNAL_SERVICE_TOKEN}   # REQUIRED env var

matching:
  high-confidence-threshold: 90    # Tune this to tighten/loosen auto-matching

management:
  endpoints:
    web:
      exposure:
        include: health,info       # Health check endpoint for load balancers
```

**`ddl-auto: validate`**: Hibernate checks on startup that the JPA entity fields match the actual database columns. If they don't match (e.g. someone added a column via Flyway but forgot to update the entity), the app refuses to start. This prevents silent schema drift.

**Why `bank_feed` schema in Flyway but not in `spring.datasource`**: The datasource connects to the whole `phoenix_db` database. Flyway is scoped to the `bank_feed` schema — it will only track and run migrations there, leaving Django's `public` schema untouched.

---

## 11. Database Migration

### `V1__create_bank_feed_schema.sql` — Flyway migration (created)
**Location**: `src/main/resources/db/migration/V1__create_bank_feed_schema.sql`
**Purpose**: Creates the `bank_feed` schema and the `transactions` table. Flyway runs this automatically on the first startup. It is versioned (`V1__`) so it only runs once — subsequent startups skip it.

**Table: `bank_feed.transactions`**:
| Column | Type | Notes |
|---|---|---|
| `id` | `UUID` | Auto-generated via `gen_random_uuid()` |
| `bank_ref` | `VARCHAR(512)` | Bank's reference — NOT NULL |
| `amount` | `NUMERIC(18,2)` | 18 significant digits, 2 decimal places — NOT NULL |
| `bank_account_id` | `INTEGER` | FK to Django's `banks_bankaccount.id` |
| `value_date` | `DATE` | When the bank valued the transaction |
| `posting_date` | `DATE` | When it was posted |
| `direction` | `VARCHAR(10)` | `"CREDIT"` or `"DEBIT"` |
| `reference` | `VARCHAR(512)` | Optional reference field |
| `narration` | `TEXT` | Full narration from bank |
| `balance_after` | `NUMERIC(18,2)` | Running balance |
| `matched` | `BOOLEAN` | Default `FALSE` |
| `match_confidence` | `VARCHAR(20)` | `"HIGH"`, `"MEDIUM"`, `"LOW"` |
| `matched_gl_entry_id` | `INTEGER` | ID of matched ERP entry (future use) |
| `matched_at` | `TIMESTAMPTZ` | When the match was made |
| `created_at` | `TIMESTAMPTZ` | `DEFAULT NOW()` |

**Unique constraint**: `UNIQUE (bank_account_id, bank_ref)` — prevents the same bank transaction from being stored twice. Enforced at the database level in addition to the application-level check in `IngestAndMatchController`.

**Indexes**:
- `idx_bank_txn_account_date` on `(bank_account_id, value_date)` — `ErpPaymentReader`'s query filters on these columns
- `idx_bank_txn_matched` on `(matched, bank_account_id)` — for reporting queries (e.g. "show me all unmatched transactions for account X")

---

## 12. Disabled Components

The following files previously contained active Spring components that depended on the Mono API architecture. They have been reduced to empty stubs to allow the project to compile without their now-irrelevant dependencies.

### `connector/MonoConnector.java` — Disabled
**Was**: A `@Component` that authenticated with the Mono Open Banking API, fetched bank statements, and returned `List<RawBankTransaction>`. Required Mono API keys, consent tokens, and retry logic.
**Now**: An empty class with no annotations. Not a Spring bean.
**Why disabled not deleted**: Preserves the class name in source control history. The file compiles cleanly and does not affect the running application.

### `polling/NightlyReconciliationJob.java` — Disabled
**Was**: A `@Component` with `@Scheduled(cron = "0 0 2 * * ?")` that ran at 2am, iterated over connected accounts, called `MonoConnector`, and dispatched reconciliation work.
**Now**: An empty class with no annotations.

### `consent/ConsentVerificationService.java` — Disabled
**Was**: A `@Service` with `@Cacheable` and `@CacheEvict` that checked whether a bank account had a valid Mono consent token and managed consent expiry.
**Now**: An empty class with no annotations.

### `polling/PullCursorRepository.java` — Already empty stub
A cursor-tracking repository for the Mono polling pipeline. Already an empty class before this work. Left as-is.

### `monitoring/PollingMetric.java` — Already empty stub
A metrics class for the Mono polling pipeline. Already an empty class. Left as-is.

---

## 13. Environment Variables Required

These must be set before starting the service:

| Variable | Required | Default | Description |
|---|---|---|---|
| `DB_PASSWORD` | **Yes** | none | PostgreSQL password for `phoenix_db`. Same as Django's `samore7` |
| `DJANGO_INTERNAL_SERVICE_TOKEN` | **Yes** | none | Shared secret. Must match what Django sends in `Authorization: Token <value>` header |
| `DB_USERNAME` | No | `phoenix_user` | PostgreSQL username. Must have read access to Django's `public` schema tables and write access to `bank_feed` schema |
| `DJANGO_BASE_URL` | No | `http://localhost:8000` | Only needed if `DjangoReconciliationClient` is called |

**Starting the service**:
```powershell
$env:DB_PASSWORD = "samore7"
$env:DJANGO_INTERNAL_SERVICE_TOKEN = "your-token-here"
cd "D:\Users\User\Desktop\java-apps\Bank-Recon"
.\gradlew bootRun
```

To get the Django service token: in the Django ERP, the token belongs to a service account user. Run:
```python
# In Django shell: .\my_env\Scripts\python.exe manage.py shell
from rest_framework.authtoken.models import Token
from django.contrib.auth import get_user_model
User = get_user_model()
user = User.objects.get(username='internal-service')  # or whatever the service account is
print(Token.objects.get(user=user).key)
```

---

## 14. JSON Contract with Django

### Request (Django → Java)
```json
POST /api/internal/bank-feed/ingest-and-match
Authorization: Token abc123servicetoken
Content-Type: application/json

{
  "reconciliationId": 42,
  "bankAccountId": 7,
  "reconciliationDate": "2026-05-20",
  "transactions": [
    {
      "bankRef": "NXG2026052009876",
      "valueDate": "2026-05-20",
      "narration": "NIP/PETER ADEMOYE/LOAN PMT LN-2026-00123",
      "direction": "CREDIT",
      "amount": "50000.00",
      "balanceAfter": "1250000.00"
    },
    {
      "bankRef": "NXG2026052009877",
      "valueDate": "2026-05-20",
      "narration": "USSD WDL/ATM WITHDRAWAL",
      "direction": "DEBIT",
      "amount": "5000.00",
      "balanceAfter": "1245000.00"
    }
  ]
}
```

### Response (Java → Django)
```json
HTTP 200 OK
Content-Type: application/json

{
  "matchedCount": 1,
  "unmatchedBankCount": 0,
  "unmatchedErpCount": 0,
  "exceptions": []
}
```

### Response with exceptions
```json
{
  "matchedCount": 3,
  "unmatchedBankCount": 1,
  "unmatchedErpCount": 2,
  "exceptions": [
    {
      "exceptionType": "bank_only",
      "bankTransactionId": "550e8400-e29b-41d4-a716-446655440000",
      "bankAmount": 75000.00,
      "bankNarration": "NIP/UNKNOWN SENDER/REF 99887",
      "bankDate": "2026-05-20",
      "loanPaymentId": null,
      "erpAmount": null,
      "erpNarration": null,
      "erpDate": null
    },
    {
      "exceptionType": "erp_only",
      "bankTransactionId": null,
      "bankAmount": null,
      "bankNarration": null,
      "bankDate": null,
      "loanPaymentId": 1054,
      "erpAmount": 30000.00,
      "erpNarration": "LOAN REPAYMENT LN-2026-00456 | Officer: JAMES OKAFOR",
      "erpDate": "2026-05-20"
    }
  ]
}
```

**Django reads this as**:
- `outcome['matchedCount']` → stored on `DailyReconciliation`
- `outcome['unmatchedBankCount']` → stored on `DailyReconciliation`
- `outcome['unmatchedErpCount']` → stored on `DailyReconciliation`
- `outcome['exceptions']` → each item becomes one `ReconciliationException` row
  - `exc['exceptionType']` → `ReconciliationException.exception_type`
  - `exc['bankTransactionId']` → `ReconciliationException.bank_transaction_id`
  - `exc['bankAmount']` → `ReconciliationException.bank_amount`
  - `exc['bankNarration']` → `ReconciliationException.bank_narration`
  - `exc['bankDate']` → `ReconciliationException.bank_date`
  - `exc['loanPaymentId']` → `ReconciliationException.loan_payment_id`
  - `exc['erpAmount']` → `ReconciliationException.erp_amount`
  - `exc['erpNarration']` → `ReconciliationException.erp_narration`
  - `exc['erpDate']` → `ReconciliationException.erp_date`
