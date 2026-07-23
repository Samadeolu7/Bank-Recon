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

        int fuzzyScore = referenceMatcher.score(bank.getNarration(), erp.getNarration());

        int total = exactMatcher.score(bank, erp);
        total += fuzzyScore;
        total += toleranceMatcher.score(bank.getAmount(), erp.getAmount());
        total += referenceTier.points();

        // Bonus: loan number appears in bank narration (NIP transfers often include loan ref)
        boolean loanNumberInNarration = erp.getLoanNumber() != null
                && bank.getNarration() != null
                && bank.getNarration().contains(erp.getLoanNumber());
        if (loanNumberInNarration) {
            total += 40;
        }

        // Any signal beyond raw amount+date coincidence — see MatchResult's
        // hasReferenceSignal javadoc for why TransactionMatcher needs this
        // distinct from referenceWholeMatch (which only fires for the
        // strongest tier). fuzzyScore's own >=0.70-similarity floor (20
        // points) is treated as a genuine signal here, not just a tie-breaker.
        boolean hasReferenceSignal = referenceTier != BankReferenceMatcher.Tier.NONE
                || loanNumberInNarration
                || fuzzyScore > 0;

        boolean exactAmount = bank.getAmount() != null && erp.getAmount() != null
                && bank.getAmount().compareTo(erp.getAmount()) == 0;

        // The officer-entered bank reference is the only truly idempotent
        // identifier here — amount+date matching is a heuristic that can
        // coincidentally line up for two unrelated payments, but the officer
        // was specifically told to copy something from the transaction into
        // the ERP description so it could be traced back. A verbatim whole
        // match is therefore treated as authoritative — floored at the
        // high-confidence threshold — but ONLY when the amount also agrees:
        // found live, a customer's single ₦4,000 transfer recorded as two
        // ERP entries (₦1,000 + ₦3,000) sharing the same reference got the
        // ₦3,000 entry silently committed against the ₦4,000 line on the
        // reference floor alone. A reference hit with a WRONG amount is a
        // split/partial-recording signature, which a human must resolve.
        boolean referenceWholeMatch = referenceTier == BankReferenceMatcher.Tier.WHOLE;
        if (referenceWholeMatch && exactAmount) {
            total = Math.max(total, highThreshold);
        }

        // When the officer DID enter a bank reference and none of it appears
        // in this bank line (and the loan number doesn't either), that's not
        // merely absence of corroboration — it's an explicit contradiction.
        boolean referenceContradicted = referenceTier == BankReferenceMatcher.Tier.NONE
                && erp.getBankReference() != null
                && !erp.getBankReference().isBlank()
                && !loanNumberInNarration;

        // The auto-commit policy, stated as one rule (director's decision
        // after amount+date-coincidence commits kept producing confusing
        // wrong matches): HIGH — the only confidence Django auto-commits —
        // requires the amount to match EXACTLY and a genuine reference-
        // grade signal (officer reference / loan number in narration /
        // near-verbatim narration similarity) that is not contradicted.
        // Everything else can still be OFFERED (Django surfaces sub-HIGH
        // matches as linkable review suggestions) but never silently
        // committed. Date proximity still contributes to the score, so it
        // keeps ordering candidates (which day's payment wins for a
        // recurring same-reference payer) without ever sufficing alone.
        boolean autoCommitEligible = exactAmount && hasReferenceSignal && !referenceContradicted;
        if (!autoCommitEligible) {
            total = Math.min(total, highThreshold - 1);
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
                .hasReferenceSignal(hasReferenceSignal)
                .build();
    }
}
