package com.java.bankrecon.matching;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FuzzyReferenceMatcherTest {

    private final FuzzyReferenceMatcher matcher = new FuzzyReferenceMatcher();

    @Test
    void erpDescriptionWrappingTheBankNarrationVerbatimScoresMaximally() {
        // The exact live shape: BankPayment.post_payment() builds the ERP
        // description as "Bank Payment: {ref} - " + bank narration
        // verbatim. Raw Levenshtein similarity here is ~68% (33-char
        // prefix), just under the 70% floor — containment must catch it.
        String bankNarration = "Stamp Duty Charge on 2 TXNS FRM 30-06-2026 to 30-0 Ref2 TRANSACTION(S)";
        String erpNarration = "Bank Payment: EXP-2026-000014 - " + bankNarration;
        assertEquals(40, matcher.score(bankNarration, erpNarration));
    }

    @Test
    void containmentWorksInEitherDirection() {
        String bankNarration = "Some prefix text - Stamp Duty Charge on 2 TXNS";
        String erpNarration = "Stamp Duty Charge on 2 TXNS";
        assertEquals(40, matcher.score(bankNarration, erpNarration));
    }

    @Test
    void shortCoincidentalOverlapBelowTheFloorDoesNotCountAsContainment() {
        // "OK" is technically a substring of both, but far too short to be
        // a real narration — must fall through to ordinary Levenshtein
        // scoring, which for these two completely unrelated strings is 0.
        assertEquals(0, matcher.score("OK", "OK completely unrelated transaction text here"));
    }

    @Test
    void unrelatedNarrationsOfSimilarLengthStillScoreZero() {
        assertEquals(0, matcher.score(
                "Transfer from ADEBAYO OLUWASEUN",
                "Withdrawal by CHUKWUEMEKA OBI"));
    }

    @Test
    void highSimilarityWithoutContainmentStillUsesLevenshteinTier() {
        // Same length, one character swapped at the very end — neither
        // string is a substring of the other, so this exercises the
        // original edit-distance path unmodified. distance=1, len=16,
        // similarity = 1 - 1/16 = 0.9375 -> the 40-point (>=0.85) tier.
        assertEquals(40, matcher.score(
                "ABCDEFGHIJKLMNOP",
                "ABCDEFGHIJKLMNOQ"));
    }
}
