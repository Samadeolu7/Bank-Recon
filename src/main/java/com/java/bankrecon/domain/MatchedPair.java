package com.java.bankrecon.domain;

/**
 * A confirmed match, returned to Django so it can persist the result onto
 * its own BankFeedTransaction row — Bank-Recon has no database of its own
 * to persist this onto.
 */
public class MatchedPair {
    private String bankTransactionId;
    private Integer erpPaymentId;
    private String confidence;
    private String direction;

    public static Builder builder() {
        return new Builder();
    }

    public String getBankTransactionId() {
        return bankTransactionId;
    }

    public void setBankTransactionId(String bankTransactionId) {
        this.bankTransactionId = bankTransactionId;
    }

    public Integer getErpPaymentId() {
        return erpPaymentId;
    }

    public void setErpPaymentId(Integer erpPaymentId) {
        this.erpPaymentId = erpPaymentId;
    }

    public String getConfidence() {
        return confidence;
    }

    public void setConfidence(String confidence) {
        this.confidence = confidence;
    }

    public String getDirection() {
        return direction;
    }

    public void setDirection(String direction) {
        this.direction = direction;
    }

    public static class Builder {
        private final MatchedPair value = new MatchedPair();

        public Builder bankTransactionId(String bankTransactionId) {
            value.setBankTransactionId(bankTransactionId);
            return this;
        }

        public Builder erpPaymentId(Integer erpPaymentId) {
            value.setErpPaymentId(erpPaymentId);
            return this;
        }

        public Builder confidence(String confidence) {
            value.setConfidence(confidence);
            return this;
        }

        public Builder direction(String direction) {
            value.setDirection(direction);
            return this;
        }

        public MatchedPair build() {
            return value;
        }
    }
}
