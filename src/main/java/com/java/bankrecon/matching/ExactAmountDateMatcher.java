package com.java.bankrecon.matching;

import com.java.bankrecon.domain.BankTransaction;
import com.java.bankrecon.domain.ErpPayment;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.temporal.ChronoUnit;

/**
 * Scores the match between a bank transaction and an ERP payment
 * based on amount and date equality.
 *
 * Note: uses compareTo() not equals() for BigDecimal — equals() also compares scale
 * so 100.00.equals(100.0) is FALSE. compareTo() returns 0 for equal values regardless
 * of scale, which is what we want.
 *
 * dateToleranceDays is deliberately kept tight (default 1) even though
 * Django's candidate pool now spans a much wider window (days on either
 * side of the reconciliation date, to catch late-posted transactions) —
 * a same-amount pair whose dates are further apart than this should only
 * ever earn the 60-point "amount-only" score, not the full 100. Widening
 * the candidate pool and widening this tolerance are separate concerns:
 * the former decides what's even considered, the latter decides how
 * strong a coincidence "same day-ish" is once two amounts already match.
 *
 * Scoring is graduated by date proximity rather than a flat pass/fail on
 * the tolerance window. An identical-amount pair on the exact same day
 * (100) must always outscore one that merely falls within the tolerance
 * window but isn't exact (80) — otherwise two candidates tie outright.
 * That tie is catastrophic for daily-recurring identical-amount fees
 * (e.g. VAT, stamp duty): confirmed in production as a cascading
 * criss-cross where a payment for day D got matched to day D-1's bank
 * line (an arbitrary tie-break), which pushed day D-1's own payment onto
 * day D-2's line, and so on across multiple consecutive days. Giving the
 * exact-day match a strictly higher score than the near-day one ensures
 * each payment claims its own day's line first, and a near-day match now
 * needs corroborating signal (narration/reference) to clear the
 * high-confidence threshold on its own — appropriate, since "close but
 * not exact" is a genuinely weaker signal than "exact".
 */
@Component
public class ExactAmountDateMatcher {

    private static final int EXACT_DATE_SCORE = 100;
    private static final int WITHIN_TOLERANCE_SCORE = 80;
    private static final int AMOUNT_ONLY_SCORE = 60;

    @Value("${matching.date-tolerance-days:1}")
    private int dateToleranceDays;

    public int score(BankTransaction bankTx, ErpPayment erp) {
        boolean amountMatch = bankTx.getAmount().compareTo(erp.getAmount()) == 0;
        if (!amountMatch) return 0;

        long daysApart = Math.abs(ChronoUnit.DAYS.between(erp.getPaymentDate(), bankTx.getValueDate()));
        if (daysApart == 0) return EXACT_DATE_SCORE;
        if (daysApart <= dateToleranceDays) return WITHIN_TOLERANCE_SCORE;
        return AMOUNT_ONLY_SCORE;
    }
}
