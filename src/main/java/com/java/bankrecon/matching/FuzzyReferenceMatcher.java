package com.java.bankrecon.matching;

import org.springframework.stereotype.Component;

/**
 * Scores narration similarity between a bank transaction and an ERP payment
 * using Levenshtein edit distance.
 *
 * Bank narrations are often truncated or abbreviated:
 * ERP: "PHEONIX TECH CONSULT / INV-2026-001 / PETER"
 * Bank: "PHEONIX TECH/PETER ADEMOYE"
 * A distance ≤ 15% of the longer string length is treated as likely the same transaction.
 */
@Component
public class FuzzyReferenceMatcher {

    // Below this, a coincidental short substring overlap ("OK", "REF")
    // shouldn't count as containment — only applied to the SHORTER of the
    // two strings, so a short bank narration fully embedded in a long ERP
    // description (or vice versa) still qualifies once it's long enough to
    // be a real narration rather than noise.
    private static final int MIN_CONTAINMENT_LENGTH = 10;

    public int score(String bankNarration, String erpNarration) {
        if (bankNarration == null || erpNarration == null) return 0;
        String a = bankNarration.toUpperCase().trim();
        String b = erpNarration.toUpperCase().trim();
        if (a.isEmpty() || b.isEmpty()) return 0;

        // One string being a literal, contiguous substring of the other is
        // a stronger signal than edit-distance similarity can express.
        // Found live: BankPayment.post_payment() builds an ERP description
        // as "Bank Payment: {ref} - " + <bank narration verbatim> when a
        // director resolves a bank_only exception (stamp duty, bank
        // charges) to an expense — every character of the bank narration
        // survives completely unaltered, but a moderately long prefix
        // alone pushed Levenshtein similarity to ~68%, just under the 70%
        // floor, so the freshly-posted expense never auto-matched its own
        // originating bank line on the next rerun. Plain containment
        // catches this (and any other prefix/suffix-wrapped narration)
        // regardless of how long the wrapper text is.
        int shorterLen = Math.min(a.length(), b.length());
        if (shorterLen >= MIN_CONTAINMENT_LENGTH && (a.contains(b) || b.contains(a))) {
            return 40;
        }

        int distance = levenshteinDistance(a, b);
        int maxLen = Math.max(a.length(), b.length());
        double similarity = 1.0 - ((double) distance / maxLen);
        if (similarity >= 0.85) return 40;
        if (similarity >= 0.70) return 20;
        return 0;
    }

    private int levenshteinDistance(String a, String b) {
        int m = a.length(), n = b.length();
        int[][] dp = new int[m + 1][n + 1];
        for (int i = 0; i <= m; i++) dp[i][0] = i;
        for (int j = 0; j <= n; j++) dp[0][j] = j;
        for (int i = 1; i <= m; i++) {
            for (int j = 1; j <= n; j++) {
                if (a.charAt(i - 1) == b.charAt(j - 1)) {
                    dp[i][j] = dp[i - 1][j - 1];
                } else {
                    dp[i][j] = 1 + Math.min(dp[i - 1][j - 1],
                            Math.min(dp[i - 1][j], dp[i][j - 1]));
                }
            }
        }
        return dp[m][n];
    }
}