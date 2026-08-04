# Bank-Recon

A Java/Spring Boot service that reconciles bank statements against loan repayment records for a microfinance lending operation. Built as the Java counterpart to the [PHEONIX](https://github.com/Samadeolu7/PHEONIX) Django ERP — same production system, same database, different language for a different job.

## What it does

Branch managers upload a daily bank statement CSV. This service ingests the transactions, matches them against outstanding ERP loan payments, and returns a full reconciliation outcome — matched pairs, unmatched bank credits, and unmatched ERP payments (potential fraud/error alerts) — in a single synchronous HTTP round trip.

```
Branch Manager uploads bank CSV
        ↓
Django parses CSV → POSTs to Java service
        ↓
Java stores transactions, reads ERP payments via JDBC, runs the matcher
        ↓
Java returns ReconciliationOutcome JSON synchronously
        ↓
Django creates exception records and marks the day reconciled
```

This replaced an earlier design that polled the Mono open banking API on a nightly cron — that approach was fragile (depended on a consent flow), asynchronous (no reliable signal when reconciliation finished), and couldn't run on demand. The upload-based rewrite makes Java a stateless computation engine that Django calls directly.

## Matching engine

Three independent scorers combine into a weighted confidence score for each candidate bank/ERP pair:

| Signal | Logic | Max score |
|---|---|---|
| Exact amount + date | Amount match with ±1 day tolerance (bank value dates often lag ERP posting dates by a day) | 100 |
| Fuzzy narration match | Levenshtein similarity between bank and ERP narrations, since bank narrations are often truncated | 40 |
| Amount tolerance | Catches rounding/bank charges — tolerance is `min(0.5% of amount, ₦500)` | 20 |
| Loan number in narration | Bonus if the ERP loan reference appears in the bank narration (e.g. NIP/USSD transfers) | +40 |

Matches are declared ERP-first: the service loops over ERP payments (not bank transactions) looking for a bank match, because the ERP is the accountability source — every ERP payment must be justified by a bank entry. Anything left over becomes a flagged exception. A greedy exclusion set prevents one bank transaction from being matched to more than one ERP payment.

## Tech stack

Java 21, Spring Boot, Gradle, PostgreSQL (shared `phoenix_db` with the Django ERP), Docker.

## More detail

A full technical write-up — domain layer, DTOs, controller, repository layer, security, and the JSON contract with Django — lives in [`BANK_RECON_IMPLEMENTATION_SUMMARY.md`](./BANK_RECON_IMPLEMENTATION_SUMMARY.md).
