package com.java.bankrecon.domain;

import java.util.List;

/**
 * The result of a reconciliation run — returned synchronously to Django.
 * Field names match what Django's StatementUploadView reads from outcome.get(...).
 */
public class ReconciliationOutcome {
    private int matchedCount;
    private int unmatchedBankCount;   // In bank, not in ERP — unidentified deposits
    private int unmatchedErpCount;    // In ERP, not in bank — officer may have lied
    private List<MatchedPair> matches;
    private List<ReconciliationException> exceptions;

    public static Builder builder() {
        return new Builder();
    }

    public int getMatchedCount() {
        return matchedCount;
    }

    public void setMatchedCount(int matchedCount) {
        this.matchedCount = matchedCount;
    }

    public int getUnmatchedBankCount() {
        return unmatchedBankCount;
    }

    public void setUnmatchedBankCount(int unmatchedBankCount) {
        this.unmatchedBankCount = unmatchedBankCount;
    }

    public int getUnmatchedErpCount() {
        return unmatchedErpCount;
    }

    public void setUnmatchedErpCount(int unmatchedErpCount) {
        this.unmatchedErpCount = unmatchedErpCount;
    }

    public List<MatchedPair> getMatches() {
        return matches;
    }

    public void setMatches(List<MatchedPair> matches) {
        this.matches = matches;
    }

    public List<ReconciliationException> getExceptions() {
        return exceptions;
    }

    public void setExceptions(List<ReconciliationException> exceptions) {
        this.exceptions = exceptions;
    }

    public static class Builder {
        private final ReconciliationOutcome value = new ReconciliationOutcome();

        public Builder matchedCount(int matchedCount) {
            value.setMatchedCount(matchedCount);
            return this;
        }

        public Builder unmatchedBankCount(int unmatchedBankCount) {
            value.setUnmatchedBankCount(unmatchedBankCount);
            return this;
        }

        public Builder unmatchedErpCount(int unmatchedErpCount) {
            value.setUnmatchedErpCount(unmatchedErpCount);
            return this;
        }

        public Builder matches(List<MatchedPair> matches) {
            value.setMatches(matches);
            return this;
        }

        public Builder exceptions(List<ReconciliationException> exceptions) {
            value.setExceptions(exceptions);
            return this;
        }

        public ReconciliationOutcome build() {
            return value;
        }
    }
}
