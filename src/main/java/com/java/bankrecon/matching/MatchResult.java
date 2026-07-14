package com.java.bankrecon.matching;

import com.java.bankrecon.domain.BankTransaction;
import com.java.bankrecon.domain.MatchConfidence;

/**
 * The score result of matching a single bank transaction candidate
 * against an ERP payment. Used internally by MatchScorer and TransactionMatcher.
 */
public class MatchResult {
    private BankTransaction bankTransaction;
    private int score;
    private MatchConfidence confidence;
    // Whether BankReferenceMatcher found the officer-entered reference
    // verbatim in the bank record — treated as authoritative (see
    // MatchScorer/TransactionMatcher) because it's the only truly
    // idempotent identifier available, unlike amount+date coincidence.
    private boolean referenceWholeMatch;

    public static Builder builder() {
        return new Builder();
    }

    public BankTransaction getBankTransaction() {
        return bankTransaction;
    }

    public void setBankTransaction(BankTransaction bankTransaction) {
        this.bankTransaction = bankTransaction;
    }

    public int getScore() {
        return score;
    }

    public void setScore(int score) {
        this.score = score;
    }

    public MatchConfidence getConfidence() {
        return confidence;
    }

    public void setConfidence(MatchConfidence confidence) {
        this.confidence = confidence;
    }

    public boolean isReferenceWholeMatch() {
        return referenceWholeMatch;
    }

    public void setReferenceWholeMatch(boolean referenceWholeMatch) {
        this.referenceWholeMatch = referenceWholeMatch;
    }

    public static class Builder {
        private final MatchResult value = new MatchResult();

        public Builder bankTransaction(BankTransaction bankTransaction) {
            value.setBankTransaction(bankTransaction);
            return this;
        }

        public Builder score(int score) {
            value.setScore(score);
            return this;
        }

        public Builder confidence(MatchConfidence confidence) {
            value.setConfidence(confidence);
            return this;
        }

        public Builder referenceWholeMatch(boolean referenceWholeMatch) {
            value.setReferenceWholeMatch(referenceWholeMatch);
            return this;
        }

        public MatchResult build() {
            return value;
        }
    }
}
