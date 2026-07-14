package com.java.bankrecon.matching;

import com.java.bankrecon.domain.BankTransaction;
import com.java.bankrecon.domain.ErpPayment;
import com.java.bankrecon.domain.MatchConfidence;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Combines all matchers to produce a MatchResult score for a given
 * (ErpPayment, BankTransaction) pair. Higher score = more likely the same payment.
 */
@Component
public class MatchScorer {

    private final ExactAmountDateMatcher exactMatcher;
    private final FuzzyReferenceMatcher referenceMatcher;
    private final ToleranceMatcher toleranceMatcher;
    private final BankReferenceMatcher bankReferenceMatcher;

    public MatchScorer(ExactAmountDateMatcher exactMatcher,
                       FuzzyReferenceMatcher referenceMatcher,
                       ToleranceMatcher toleranceMatcher,
                       BankReferenceMatcher bankReferenceMatcher) {
        this.exactMatcher = exactMatcher;
        this.referenceMatcher = referenceMatcher;
        this.toleranceMatcher = toleranceMatcher;
        this.bankReferenceMatcher = bankReferenceMatcher;
    }

    @Value("${matching.high-confidence-threshold:90}")
    private int highThreshold;

    public MatchResult scoreErpVsBank(ErpPayment erp, BankTransaction bank) {
        BankReferenceMatcher.Tier referenceTier = bankReferenceMatcher.tier(erp, bank);

        int total = exactMatcher.score(bank, erp);
        total += referenceMatcher.score(bank.getNarration(), erp.getNarration());
        total += toleranceMatcher.score(bank.getAmount(), erp.getAmount());
        total += referenceTier.points();

        // Bonus: loan number appears in bank narration (NIP transfers often include loan ref)
        if (erp.getLoanNumber() != null
                && bank.getNarration() != null
                && bank.getNarration().contains(erp.getLoanNumber())) {
            total += 40;
        }

        // The officer-entered bank reference is the only truly idempotent
        // identifier here — amount+date matching is a heuristic that can
        // coincidentally line up for two unrelated payments, but the officer
        // was specifically told to copy something from the transaction into
        // the ERP description so it could be traced back. A verbatim whole
        // match is therefore treated as authoritative: it's floored at the
        // high-confidence threshold (not overwritten — other signals can
        // still push it higher) regardless of how amount/date happen to
        // score for this particular pair.
        boolean referenceWholeMatch = referenceTier == BankReferenceMatcher.Tier.WHOLE;
        if (referenceWholeMatch) {
            total = Math.max(total, highThreshold);
        }

        MatchConfidence confidence;
        if (total >= highThreshold) {
            confidence = MatchConfidence.HIGH;
        } else if (total >= 60) {
            confidence = MatchConfidence.MEDIUM;
        } else {
            confidence = MatchConfidence.LOW;
        }

        return MatchResult.builder()
                .bankTransaction(bank)
                .score(total)
                .confidence(confidence)
                .referenceWholeMatch(referenceWholeMatch)
                .build();
    }
}
