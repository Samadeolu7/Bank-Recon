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
    void wholeReferenceMatchWinsOverSameDayAmountCoincidenceWithNoReference() {
        // Two candidate bank transactions for the same ERP payment:
        //  - "coincidence" has the exact amount and exact date, but nothing
        //    identifying it as this specific payment (no reference signal).
        //  - "genuine" is 5 days later with a materially different amount
        //    (well outside tolerance), but the officer's exact bank
        //    reference appears verbatim in its narration.
        // The reference is the only truly idempotent identifier here — the
        // genuine one must win despite scoring lower on raw amount+date.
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

        assertEquals(1, outcome.getMatchedCount());
        assertEquals("bft-genuine", outcome.getMatches().get(0).getBankTransactionId());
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
        // score reflects only ExactAmountDateMatcher's contribution.
        LocalDate erpDate = LocalDate.of(2026, 7, 10);
        ErpPayment erp = erpPayment(30, new BigDecimal("1000.00"), erpDate, "Loan repayment LN-030");
        BankTransaction withinTolerance = bankTx("bft-30a", "REF30A", new BigDecimal("1000.00"),
                erpDate.plusDays(3), "POS settlement batch 55219", Direction.CREDIT);

        MatchResult result = scorer.scoreErpVsBank(erp, withinTolerance);

        assertEquals(100, result.getScore());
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
    void debitSideIsReconciledWhenErpDebitPaymentsProvided() {
        LocalDate date = LocalDate.of(2026, 7, 6);
        BankTransaction debitTx = bankTx("bft-6", "REF6", new BigDecimal("7500.00"), date, "Disbursement to client", Direction.DEBIT);

        ReconciliationOutcome outcome = matcher.reconcile(List.of(debitTx), List.of(), List.of(), date);

        assertEquals(1, outcome.getUnmatchedBankCount());
        assertEquals("DEBIT", outcome.getExceptions().get(0).getDirection());
    }
}
