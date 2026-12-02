package com.java.bankrecon.matching;

import com.java.bankrecon.domain.BankTransaction;
import com.java.bankrecon.domain.Direction;
import com.java.bankrecon.domain.ErpPayment;
import com.java.bankrecon.domain.MatchConfidence;
import com.java.bankrecon.domain.MatchedPair;
import com.java.bankrecon.domain.ReconciliationException;
import com.java.bankrecon.domain.ReconciliationOutcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TransactionMatcher is a pure function over its inputs — no database, no
 * side effects. These tests cover the matching-pool fix (a confirmed match
 * must be reported in `matches` so Django can persist it, not silently lost)
 * and the credit/debit-opt-in behaviour.
 */
class TransactionMatcherTest {

    private TransactionMatcher matcher;

    @BeforeEach
    void setUp() {
        ExactAmountDateMatcher exactMatcher = new ExactAmountDateMatcher();
        setField(exactMatcher, "dateToleranceDays", 1);

        MatchScorer scorer = new MatchScorer(
                exactMatcher,
                new FuzzyReferenceMatcher(),
                new ToleranceMatcher(),
                new BankReferenceMatcher());
        setField(scorer, "highThreshold", 90);

        matcher = new TransactionMatcher(scorer, new ToleranceMatcher(), new BankReferenceMatcher());
        setField(matcher, "highThreshold", 90);
    }

    private static void setField(Object target, String fieldName, Object value) {
        try {
            var field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    private BankTransaction bankTx(String id, String bankRef, BigDecimal amount, LocalDate date, String narration, Direction direction) {
        BankTransaction tx = new BankTransaction();
        tx.setId(id);
        tx.setBankRef(bankRef);
        tx.setAmount(amount);
        tx.setValueDate(date);
        tx.setNarration(narration);
        tx.setDirection(direction);
        return tx;
    }

    private ErpPayment erpPayment(Integer id, BigDecimal amount, LocalDate date, String narration) {
        ErpPayment erp = new ErpPayment();
        erp.setPaymentId(id);
        erp.setAmount(amount);
        erp.setPaymentDate(date);
        erp.setNarration(narration);
        return erp;
    }

    @Test
    void confirmedMatchIsReturnedInMatchesList() {
        LocalDate date = LocalDate.of(2026, 7, 1);
        BankTransaction tx = bankTx("bft-1", "REF1", new BigDecimal("5000.00"), date, "Loan repayment LN-001", Direction.CREDIT);
        ErpPayment erp = erpPayment(1, new BigDecimal("5000.00"), date, "Loan repayment LN-001");

        ReconciliationOutcome outcome = matcher.reconcile(List.of(tx), List.of(erp), null, date);

        assertEquals(1, outcome.getMatchedCount());
        assertEquals(0, outcome.getUnmatchedBankCount());
        assertEquals(0, outcome.getUnmatchedErpCount());

        assertEquals(1, outcome.getMatches().size());
        MatchedPair match = outcome.getMatches().get(0);
        assertEquals("bft-1", match.getBankTransactionId());
        assertEquals(1, match.getErpPaymentId());
        assertEquals(MatchConfidence.HIGH.name(), match.getConfidence());
        assertEquals("CREDIT", match.getDirection());
    }

    @Test
    void erpPaymentWithNoBankCandidateBecomesErpOnlyException() {
        // Regression test for the matching-pool bug: an ERP payment with
        // nothing to match against (e.g. Django sent an empty candidate pool
        // because everything for this date was already claimed by an earlier
        // run) must still be reported, not silently dropped.
        LocalDate date = LocalDate.of(2026, 7, 2);
        ErpPayment erp = erpPayment(2, new BigDecimal("3000.00"), date, "Loan repayment LN-002");

        ReconciliationOutcome outcome = matcher.reconcile(List.of(), List.of(erp), null, date);

        assertEquals(0, outcome.getMatchedCount());
        assertEquals(1, outcome.getUnmatchedErpCount());
        assertTrue(outcome.getMatches().isEmpty());
        ReconciliationException exception = outcome.getExceptions().get(0);
        assertEquals("erp_only", exception.getExceptionType());
        assertEquals("CREDIT", exception.getDirection());
    }

    @Test
    void bankTransactionWithNoErpCandidateBecomesBankOnlyException() {
        LocalDate date = LocalDate.of(2026, 7, 3);
        BankTransaction tx = bankTx("bft-3", "REF3", new BigDecimal("9999.00"), date, "Unidentified deposit", Direction.CREDIT);

        ReconciliationOutcome outcome = matcher.reconcile(List.of(tx), List.of(), null, date);

        assertEquals(0, outcome.getMatchedCount());
        assertEquals(1, outcome.getUnmatchedBankCount());
        assertEquals("bank_only", outcome.getExceptions().get(0).getExceptionType());
        assertEquals("bft-3", outcome.getExceptions().get(0).getBankTransactionId());
    }

    @Test
    void alreadyClaimedBankTransactionIsNotOfferedTwice() {
        // Two ERP payments, one bank transaction that only really matches the first.
        // The shortlist/scoring must not let the second ERP payment "steal" an
        // already-claimed bank transaction.
        LocalDate date = LocalDate.of(2026, 7, 4);
        BankTransaction tx = bankTx("bft-4", "REF4", new BigDecimal("1000.00"), date, "Loan repayment LN-004", Direction.CREDIT);
        ErpPayment erpA = erpPayment(10, new BigDecimal("1000.00"), date, "Loan repayment LN-004");
        ErpPayment erpB = erpPayment(11, new BigDecimal("1000.00"), date, "Loan repayment LN-004");

        ReconciliationOutcome outcome = matcher.reconcile(List.of(tx), List.of(erpA, erpB), null, date);

        assertEquals(1, outcome.getMatchedCount());
        assertEquals(1, outcome.getMatches().size());
        assertEquals(1, outcome.getUnmatchedErpCount());
    }

    @Test
    void debitSideIsSkippedWhenErpDebitPaymentsIsNull() {
        LocalDate date = LocalDate.of(2026, 7, 5);
        BankTransaction debitTx = bankTx("bft-5", "REF5", new BigDecimal("2000.00"), date, "Disbursement", Direction.DEBIT);

        ReconciliationOutcome outcome = matcher.reconcile(List.of(debitTx), List.of(), null, date);

        assertEquals(0, outcome.getUnmatchedBankCount());
        assertTrue(outcome.getExceptions().isEmpty());
    }

    @Test
    void neitherAmountCoincidenceNorWrongAmountReferenceHitIsAutoMatched() {
        // Two candidate bank transactions for the same ERP payment, and
        // under the reference-AND-amount auto-commit policy NEITHER may be
        // silently committed:
        //  - "coincidence" has the exact amount and exact date, but nothing
        //    identifying it as this specific payment (no reference signal);
        //  - "genuine-ref" carries the officer's exact reference verbatim
        //    but at a materially different amount — the split/fee-adjusted
        //    signature that a human must resolve.
        // Both must surface as exceptions instead of one being picked.
        LocalDate erpDate = LocalDate.of(2026, 7, 10);
        LocalDate lateDate = erpDate.plusDays(5);

        ErpPayment erp = erpPayment(20, new BigDecimal("15000.00"), erpDate, "Loan repayment LN-020");
        erp.setBankReference("TRF/UNIQUE998877");

        BankTransaction coincidence = bankTx("bft-coincidence", "REFX", new BigDecimal("15000.00"), erpDate,
                "Unrelated deposit", Direction.CREDIT);
        BankTransaction genuine = bankTx("bft-genuine", "REFY", new BigDecimal("16500.00"), lateDate,
                "Transfer ref TRF/UNIQUE998877", Direction.CREDIT);

        ReconciliationOutcome outcome = matcher.reconcile(
                List.of(coincidence, genuine), List.of(erp), null, erpDate);

        assertEquals(0, outcome.getMatchedCount());
        assertEquals(1, outcome.getUnmatchedErpCount());
        assertEquals(2, outcome.getUnmatchedBankCount());
    }

    @Test
    void dateToleranceIsConfigurable() {
        MatchScorer scorer = new MatchScorer(
                new ExactAmountDateMatcher(), new FuzzyReferenceMatcher(),
                new ToleranceMatcher(), new BankReferenceMatcher());
        setField(scorer, "highThreshold", 90);
        ExactAmountDateMatcher exactMatcher =
                (ExactAmountDateMatcher) getField(scorer, "exactMatcher");
        setField(exactMatcher, "dateToleranceDays", 3);

        // Deliberately dissimilar narrations and no bank reference, so the
        // score reflects only ExactAmountDateMatcher's contribution. Widening
        // the tolerance still brings a 3-day-apart pair into consideration
        // (80, the "within tolerance but not exact" tier) rather than
        // falling all the way to the 60-point amount-only score — but it no
        // longer earns the full 100 an exact-day match gets, since a bare
        // date-proximity coincidence with no other identifying signal
        // shouldn't outscore (or tie with) an exact-day match. See
        // ExactAmountDateMatcher's class javadoc for why.
        LocalDate erpDate = LocalDate.of(2026, 7, 10);
        ErpPayment erp = erpPayment(30, new BigDecimal("1000.00"), erpDate, "Loan repayment LN-030");
        BankTransaction withinTolerance = bankTx("bft-30a", "REF30A", new BigDecimal("1000.00"),
                erpDate.plusDays(3), "POS settlement batch 55219", Direction.CREDIT);

        MatchResult result = scorer.scoreErpVsBank(erp, withinTolerance);

        assertEquals(80, result.getScore());
    }

    @Test
    void exactDayMatchWinsOverAdjacentDayCoincidenceForIdenticalRecurringAmounts() {
        // Regression test for a confirmed production cascade: a daily-
        // recurring fee (e.g. VAT, stamp duty) posted at the same amount on
        // consecutive days used to tie 100-vs-100 between the exact-day bank
        // line and the adjacent day's line (ExactAmountDateMatcher gave both
        // the full score once within the ±1 day tolerance window), so the
        // wrong one could be claimed depending on stream iteration order —
        // and because the claim is greedy, that pushed the neighbour's own
        // payment onto the next line over, cascading across several days.
        // The exact-day line must now unambiguously win.
        LocalDate erpDate = LocalDate.of(2026, 7, 15);
        ErpPayment erp = erpPayment(40, new BigDecimal("50.00"), erpDate, "Stamp duty");

        BankTransaction exactDay = bankTx("bft-40-exact", "REF40A", new BigDecimal("50.00"),
                erpDate, "Stamp duty", Direction.DEBIT);
        BankTransaction adjacentDay = bankTx("bft-40-adjacent", "REF40B", new BigDecimal("50.00"),
                erpDate.minusDays(1), "Stamp duty", Direction.DEBIT);

        ReconciliationOutcome outcome = matcher.reconcile(
                List.of(adjacentDay, exactDay), List.of(), List.of(erp), erpDate);

        assertEquals(1, outcome.getMatchedCount());
        assertEquals("bft-40-exact", outcome.getMatches().get(0).getBankTransactionId());
    }

    private static Object getField(Object target, String fieldName) {
        try {
            var field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void referenceMatchIsNotLockedOutByAnUnrelatedSameAmountSameDayPayment() {
        // Regression test for a confirmed production bug: two ₦2,000 loan
        // repayments (same amount, same day) landed on each other's bank
        // lines. Only erpWithRef has a bank reference set, and only
        // correctLine genuinely corresponds to it (verbatim substring
        // match); erpNoRef and unrelatedLine have no reference at all. The
        // old per-erp-payment loop iterated erpSide in order: whichever
        // payment came first could greedily claim whichever bank line
        // scored highest for IT — pure amount+date coincidence (100
        // points) needs no reference to clear the threshold — potentially
        // locking erpWithRef out of its own correct, reference-verified
        // line and forcing it onto the wrong one instead. The reference-
        // verified pairing must win regardless of which ERP payment
        // appears first in the input list.
        LocalDate date = LocalDate.of(2026, 7, 21);
        LocalDate nextDay = date.plusDays(1);

        ErpPayment erpWithRef = erpPayment(100, new BigDecimal("2000.00"), date, "Loan repayment LN-1139");
        erpWithRef.setBankReference("166001324500/ADEYINKA");

        ErpPayment erpNoRef = erpPayment(101, new BigDecimal("2000.00"), date, "Loan repayment LN-1143");

        BankTransaction correctLine = bankTx("bft-correct", "REF-CORRECT", new BigDecimal("2000.00"), date,
                "CPWInward:100004260721190629166001324500/ADEYINKA Ref100233203211", Direction.CREDIT);
        BankTransaction unrelatedLine = bankTx("bft-unrelated", "REF-UNRELATED", new BigDecimal("2000.00"), nextDay,
                "CPWInward:100004260722085236166034176614/NIMOTA OL Ref100235852513", Direction.CREDIT);

        // erpNoRef listed FIRST — the exact ordering that used to let it
        // steal the bank line before erpWithRef's turn came up.
        ReconciliationOutcome outcome = matcher.reconcile(
                List.of(correctLine, unrelatedLine), List.of(erpNoRef, erpWithRef), null, date);

        MatchedPair refMatch = outcome.getMatches().stream()
                .filter(m -> m.getErpPaymentId() == 100)
                .findFirst().orElseThrow(() -> new AssertionError("erpWithRef was not matched at all"));
        assertEquals("bft-correct", refMatch.getBankTransactionId());

        // erpNoRef's only remaining candidate (unrelatedLine) is a day off
        // and has no corroborating signal — WITHIN_TOLERANCE_SCORE (80) is
        // below the high-confidence threshold on its own, so it correctly
        // stays unmatched rather than being confirmed on a bare coincidence.
        // Both erpNoRef and unrelatedLine surface as ordinary exceptions,
        // never a wrong guess.
        assertEquals(1, outcome.getMatchedCount());
        assertEquals(1, outcome.getUnmatchedErpCount());
        assertEquals(1, outcome.getUnmatchedBankCount());
    }

    @Test
    void ambiguousSameAmountSameDayPairWithNoReferenceIsLeftAsExceptionsNotGuessed() {
        // Two same-amount, same-day ERP payments and bank lines, with
        // genuinely dissimilar narrations on every side — no reference
        // field, no fuzzy similarity, no loan number in common. A bare
        // amount+date score is a coin flip here (all four pairs score
        // identically), so NOTHING should be auto-matched: guessing wrong
        // would silently misfile real money exactly like the bug this
        // closes. All four rows must surface as ordinary exceptions
        // instead, left for a human who can tell them apart.
        LocalDate date = LocalDate.of(2026, 7, 22);

        ErpPayment erpA = erpPayment(200, new BigDecimal("2000.00"), date, "Loan repayment LN-2001");
        ErpPayment erpB = erpPayment(201, new BigDecimal("2000.00"), date, "Loan repayment LN-2002");

        BankTransaction bankA = bankTx("bft-200a", "REF200A", new BigDecimal("2000.00"), date,
                "CPWInward:999900001111/UNRELATED PERSON ONE", Direction.CREDIT);
        BankTransaction bankB = bankTx("bft-200b", "REF200B", new BigDecimal("2000.00"), date,
                "CPWInward:999900002222/UNRELATED PERSON TWO", Direction.CREDIT);

        ReconciliationOutcome outcome = matcher.reconcile(
                List.of(bankA, bankB), List.of(erpA, erpB), null, date);

        assertEquals(0, outcome.getMatchedCount());
        assertEquals(2, outcome.getUnmatchedErpCount());
        assertEquals(2, outcome.getUnmatchedBankCount());
        assertTrue(outcome.getMatches().isEmpty());
    }

    @Test
    void debitSideIsReconciledWhenErpDebitPaymentsProvided() {
        LocalDate date = LocalDate.of(2026, 7, 6);
        BankTransaction debitTx = bankTx("bft-6", "REF6", new BigDecimal("7500.00"), date, "Disbursement to client", Direction.DEBIT);

        ReconciliationOutcome outcome = matcher.reconcile(List.of(debitTx), List.of(), List.of(), date);

        assertEquals(1, outcome.getUnmatchedBankCount());
        assertEquals("DEBIT", outcome.getExceptions().get(0).getDirection());
    }

    @Test
    void repro_savingsDepositWithNoRefSegmentVsDuplicateLoanPaymentEntry() {
        // Faithful reproduction of the exact production shape that keeps
        // failing (LN-1095 / SVDEP-20260722-0243, 2026-07-22): a savings
        // deposit whose ERP description is JUST the raw bank narration
        // (no "| Ref:" segment at all -> bankReference is null on the
        // Django side) competing against a duplicate loan-repayment entry
        // whose own embedded reference points at a THIRD, unrelated bank
        // line entirely (already correctly claimed elsewhere in real life,
        // omitted here since it's irrelevant to this specific pair).
        LocalDate date = LocalDate.of(2026, 7, 22);

        ErpPayment duplicateLoanEntry = erpPayment(2361, new BigDecimal("2000.00"), date,
                "Loan repayment – LN-1095 | Ref: CPWInward:100004260722085236166034176614/NIMOTA OL");
        duplicateLoanEntry.setBankReference("CPWInward:100004260722085236166034176614/NIMOTA OL");

        ErpPayment savingsDeposit = erpPayment(2377, new BigDecimal("2000.00"), date,
                "CPWInward:100004260722140335166061472505/SODIQ OLA");
        // No "| Ref:" segment in the description -> Django's regex extracts
        // nothing -> bankReference stays null, exactly like the real row.

        BankTransaction kaosaratLine = bankTx("bft-kaosarat", "REFK", new BigDecimal("2000.00"), date,
                "CPWInward:100004260722154946166072829772/KAOSARAT Ref100236351870", Direction.CREDIT);
        BankTransaction sodiqOlaLine = bankTx("bft-sodiqola", "REFS", new BigDecimal("2000.00"), date,
                "CPWInward:100004260722140335166061472505/SODIQ OLA Ref100236222141", Direction.CREDIT);

        ReconciliationOutcome outcome = matcher.reconcile(
                List.of(kaosaratLine, sodiqOlaLine), List.of(duplicateLoanEntry, savingsDeposit), null, date);

        System.out.println("=== REPRO RESULT ===");
        for (MatchedPair m : outcome.getMatches()) {
            System.out.println("erpPaymentId=" + m.getErpPaymentId() + " -> bankTransactionId=" + m.getBankTransactionId()
                    + " confidence=" + m.getConfidence());
        }
        System.out.println("unmatchedBankCount=" + outcome.getUnmatchedBankCount()
                + " unmatchedErpCount=" + outcome.getUnmatchedErpCount());

        // What SHOULD happen: savingsDeposit's own narration is a near-
        // verbatim match for sodiqOlaLine's narration (FuzzyReferenceMatcher
        // should score it highly), so it should win that line. The
        // duplicate loan entry's embedded reference matches NEITHER bank
        // line, so it should be left unmatched (or, at best, fall back to
        // whichever line is left over ONLY if genuinely unambiguous).
        boolean savingsDepositMatchedSodiqOla = outcome.getMatches().stream()
                .anyMatch(m -> m.getErpPaymentId() == 2377 && "bft-sodiqola".equals(m.getBankTransactionId()));
        assertTrue(savingsDepositMatchedSodiqOla,
                "Expected payment 2377 (savings deposit) to claim the SODIQ OLA bank line via narration similarity");

        // The duplicate loan entry's officer-entered reference (NIMOTA)
        // appears in NEITHER bank line — an explicit contradiction. It may
        // still be offered as a leftover suggestion, but never as HIGH:
        // "CPWInward" is structural boilerplate, not a reference hit
        // (BankReferenceMatcher), and a contradicted reference caps the
        // score below the auto-commit threshold (MatchScorer). Django's
        // confidence gate then routes it to manual review instead of
        // silently committing customer K's payment against customer O's line.
        outcome.getMatches().stream()
                .filter(m -> m.getErpPaymentId() == 2361)
                .forEach(m -> assertTrue(!"HIGH".equals(m.getConfidence()),
                        "Payment 2361's reference contradicts every offered line — must never be HIGH"));
    }

    @Test
    void contradictedReferenceLeftoverPairIsNeverAutoCommittedAsHigh() {
        // The exact post-deploy production wrong match (payment 2483 /
        // line dbf840bf): customer K's payment and customer O's bank line
        // were each other's only same-amount leftovers (both true
        // counterparts missing from the pool), so the matcher paired them.
        // Pairing leftovers is acceptable as a SUGGESTION — but the
        // payment's own reference naming a different customer makes HIGH
        // (auto-commit) indefensible.
        LocalDate date = LocalDate.of(2026, 7, 20);

        ErpPayment kelechisPayment = erpPayment(2483, new BigDecimal("3000.00"), LocalDate.of(2026, 7, 23),
                "Loan repayment – LN-20260716-5609F2 | Ref: CPWInward:100004260723122054166143557574/KELECHI L");
        kelechisPayment.setBankReference("CPWInward:100004260723122054166143557574/KELECHI L");

        BankTransaction omotolanisLine = bankTx("bft-omotolani", "REFO", new BigDecimal("3000.00"), date,
                "CPWInward:100004260720121842165864223954/OMOTOLANI Ref100233748250", Direction.CREDIT);

        ReconciliationOutcome outcome = matcher.reconcile(
                List.of(omotolanisLine), List.of(kelechisPayment), null, date);

        outcome.getMatches().forEach(m -> assertTrue(!"HIGH".equals(m.getConfidence()),
                "A pair whose officer-entered reference contradicts the bank line must never be HIGH — got "
                        + m.getConfidence()));
    }

    @Test
    void amountAndDateCoincidenceAloneIsNeverHigh() {
        // The auto-commit policy: HIGH requires exact amount AND a genuine
        // reference signal. A same-amount same-day pair with unrelated
        // narrations and no officer reference may be offered, never
        // silently committed.
        LocalDate date = LocalDate.of(2026, 7, 20);
        ErpPayment noRefPayment = erpPayment(9001, new BigDecimal("5000.00"), date,
                "Transfer: Oladele Tayo");
        BankTransaction unrelatedLine = bankTx("bft-unrelated", "REFU", new BigDecimal("5000.00"), date,
                "CPWInward:100004260720999999999999999999/ZAINAB TI Ref100212362625", Direction.CREDIT);

        ReconciliationOutcome outcome = matcher.reconcile(
                List.of(unrelatedLine), List.of(noRefPayment), null, date);

        outcome.getMatches().forEach(m -> assertTrue(!"HIGH".equals(m.getConfidence()),
                "Amount+date coincidence with no reference signal must never be HIGH — got "
                        + m.getConfidence()));
    }

    @Test
    void wholeReferenceMatchWithWrongAmountIsNeverHigh() {
        // The KAFILAT split-payment shape: one ₦4,000 bank line, an ERP
        // entry of ₦3,000 carrying the line's exact reference. The
        // reference floor must not override the amount disagreement — a
        // ref hit with the wrong amount is a split/partial recording that
        // a human must resolve.
        LocalDate date = LocalDate.of(2026, 7, 16);
        ErpPayment splitEntry = erpPayment(1881, new BigDecimal("3000.00"), date,
                "Loan repayment – LN-1061 | Ref: CPWInward:100004260716190817165549851580/KAFILAT A");
        splitEntry.setBankReference("CPWInward:100004260716190817165549851580/KAFILAT A");
        BankTransaction fullLine = bankTx("bft-kafilat", "REFKA", new BigDecimal("4000.00"), date,
                "CPWInward:100004260716190817165549851580/KAFILAT A Ref100229919329", Direction.CREDIT);

        ReconciliationOutcome outcome = matcher.reconcile(
                List.of(fullLine), List.of(splitEntry), null, date);

        outcome.getMatches().forEach(m -> assertTrue(!"HIGH".equals(m.getConfidence()),
                "A reference hit with a mismatched amount must never be HIGH — got " + m.getConfidence()));
    }

    @Test
    void erpDescriptionWrappingTheBankNarrationVerbatimAutoMatchesAsHigh() {
        // Full production repro: a director resolves a stamp-duty bank_only
        // exception to an expense; BankPayment.post_payment() builds the
        // ERP description as "Bank Payment: {ref} - " + the bank narration
        // verbatim, no officer-entered bank reference at all. Before the
        // FuzzyReferenceMatcher containment fix, the 33-char prefix alone
        // pushed narration similarity to ~68% (just under the 70% floor),
        // so this never auto-matched and sat as an unresolved pair the
        // director had to manually Link every time.
        LocalDate date = LocalDate.of(2026, 7, 1);
        String bankNarration = "Stamp Duty Charge on 2 TXNS FRM 30-06-2026 to 30-0 Ref2 TRANSACTION(S)";

        ErpPayment feeExpense = erpPayment(3001, new BigDecimal("100.00"), date,
                "Bank Payment: EXP-2026-000014 - " + bankNarration);

        BankTransaction feeLine = bankTx("bft-stampduty", "REFSD", new BigDecimal("100.00"), date,
                bankNarration, Direction.DEBIT);

        ReconciliationOutcome outcome = matcher.reconcile(
                List.of(feeLine), List.of(), List.of(feeExpense), date);

        assertEquals(1, outcome.getMatchedCount());
        assertEquals("HIGH", outcome.getMatches().get(0).getConfidence());
        assertEquals("bft-stampduty", outcome.getMatches().get(0).getBankTransactionId());
    }

    @Test
    void exactAmountWithVerifiedReferenceIsStillHigh() {
        LocalDate date = LocalDate.of(2026, 7, 16);
        ErpPayment verified = erpPayment(1305, new BigDecimal("2000.00"), date,
                "Loan repayment – LN-1061 | Ref: CPWInward:100004260710190322165008642306/KAFILAT A");
        verified.setBankReference("CPWInward:100004260710190322165008642306/KAFILAT A");
        BankTransaction line = bankTx("bft-verified", "REFV", new BigDecimal("2000.00"), date,
                "CPWInward:100004260710190322165008642306/KAFILAT A Ref100223137546", Direction.CREDIT);

        ReconciliationOutcome outcome = matcher.reconcile(
                List.of(line), List.of(verified), null, date);

        assertEquals(1, outcome.getMatches().size());
        assertEquals("HIGH", outcome.getMatches().get(0).getConfidence(),
                "Exact amount + verified reference is exactly what auto-commit exists for");
    }

    @Test
    void pastedNarrationWithNoRefSegmentAutoMatchesAsHigh() {
        // Till-to-bank transfer: the officer pasted the bank narration into
        // the description (Django prefixes "Transfer: "); the bank line adds
        // its own trailing Ref id. No "| Ref:" segment, so no bankReference.
        LocalDate date = LocalDate.of(2026, 11, 30);
        ErpPayment pasted = erpPayment(2001, new BigDecimal("2000.00"), date,
                "Transfer: FIP:MMB/AKINDELE NAFISAT K/Transfer from AKINDELE");
        BankTransaction line = bankTx("bft-pasted", "000117886412", new BigDecimal("2000.00"), date,
                "FIP:MMB/AKINDELE NAFISAT K/Transfer from AKINDELE Ref000117886412", Direction.CREDIT);

        ReconciliationOutcome outcome = matcher.reconcile(List.of(line), List.of(pasted), null, date);

        assertEquals(1, outcome.getMatches().size());
        assertEquals("HIGH", outcome.getMatches().get(0).getConfidence());
        assertEquals(2001, outcome.getMatches().get(0).getErpPaymentId());
    }

    @Test
    void pastedNarrationPicksTheRightCustomerAmongSameAmountLines() {
        LocalDate date = LocalDate.of(2026, 11, 30);
        ErpPayment pasted = erpPayment(2002, new BigDecimal("2000.00"), date,
                "Transfer: FIP:MMB/AKINDELE NAFISAT K/Transfer from AKINDELE");
        BankTransaction other = bankTx("bft-other", "000117551338", new BigDecimal("2000.00"), date,
                "FIP:OPY/JUSTINA EREZI ODOG/Transfer from JUSTINA E Ref000117551338", Direction.CREDIT);
        BankTransaction right = bankTx("bft-right", "000117886412", new BigDecimal("2000.00"), date,
                "FIP:MMB/AKINDELE NAFISAT K/Transfer from AKINDELE Ref000117886412", Direction.CREDIT);

        ReconciliationOutcome outcome = matcher.reconcile(List.of(other, right), List.of(pasted), null, date);

        assertEquals(1, outcome.getMatches().size());
        assertEquals("bft-right", outcome.getMatches().get(0).getBankTransactionId());
        assertEquals("HIGH", outcome.getMatches().get(0).getConfidence());
    }

    @Test
    void descriptionNamingADifferentCustomerIsNotAutoMatched() {
        LocalDate date = LocalDate.of(2026, 11, 30);
        ErpPayment pasted = erpPayment(2003, new BigDecimal("3000.00"), date,
                "Transfer: FIP:OPY/KUDIRAT AZEEZ/Transfer from KUDIRAT AZEEZ");
        BankTransaction line = bankTx("bft-diff", "000117597390", new BigDecimal("3000.00"), date,
                "FIP:OPY/SHADIAT BLESSING A/Transfer from SHADIAT B Ref000117597390", Direction.CREDIT);

        ReconciliationOutcome outcome = matcher.reconcile(List.of(line), List.of(pasted), null, date);

        assertTrue(outcome.getMatches().isEmpty());
    }

    @Test
    void descriptionOfOnlyBoilerplateIsNotAReference() {
        LocalDate date = LocalDate.of(2026, 11, 30);
        ErpPayment generic = erpPayment(2004, new BigDecimal("5000.00"), date, "Transfer: transfer from");
        BankTransaction a = bankTx("bft-a", "R-A", new BigDecimal("5000.00"), date,
                "FIP:OPY/SAKIRAT ROMOKE SHO/Transfer from SAKIRAT R Ref000117512305", Direction.CREDIT);

        ReconciliationOutcome outcome = matcher.reconcile(List.of(a), List.of(generic), null, date);

        // Unambiguous amount+date alone is still never HIGH (no reference signal).
        assertTrue(outcome.getMatches().isEmpty());
    }
}
