package com.java.bankrecon.matching;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * Awards a small bonus score when two amounts are within tolerance.
 * The tolerance is the smaller of 0.5% of the ERP amount or ₦500 absolute.
 * Exact matches are already handled by ExactAmountDateMatcher — this only
 * gives points for near-matches (different amount but very close).
 */
@Component
public class ToleranceMatcher {

    private static final BigDecimal TOLERANCE_PERCENT = new BigDecimal("0.005"); // 0.5%
    private static final BigDecimal TOLERANCE_FIXED   = new BigDecimal("500");   // ₦500

    public int score(BigDecimal bankAmount, BigDecimal erpAmount) {
        if (bankAmount == null || erpAmount == null) return 0;
        BigDecimal diff = bankAmount.subtract(erpAmount).abs();
        if (diff.compareTo(BigDecimal.ZERO) == 0) return 0; // exact — handled elsewhere

        return isWithinTolerance(bankAmount, erpAmount) ? 20 : 0;
    }

    /**
     * Whether two amounts are close enough to be worth comparing at all —
     * used by TransactionMatcher to shortlist candidates before running the
     * expensive Levenshtein narration comparison, not just to award points.
     */
    public boolean isWithinTolerance(BigDecimal bankAmount, BigDecimal erpAmount) {
        if (bankAmount == null || erpAmount == null) return false;
        BigDecimal diff = bankAmount.subtract(erpAmount).abs();
        BigDecimal percentTolerance = erpAmount.abs().multiply(TOLERANCE_PERCENT);
        BigDecimal allowedTolerance = percentTolerance.min(TOLERANCE_FIXED);
        return diff.compareTo(allowedTolerance) <= 0;
    }
}
