package com.java.bankrecon.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * A single reconciliation exception — either a bank credit with no matching ERP payment,
 * an ERP payment with no bank credit, or an amount discrepancy.
 * Serialized as JSON and returned to Django which persists it in banks_reconciliationexception.
 */
public class ReconciliationException {
    private String exceptionType;  // "bank_only", "erp_only", "amount_diff"
    private String direction;      // "CREDIT" or "DEBIT" — which side of the statement this came from

    // Bank side
    private String bankTransactionId;
    private BigDecimal bankAmount;
    private String bankNarration;
    private LocalDate bankDate;

    // ERP side
    private Integer loanPaymentId;
    private BigDecimal erpAmount;
    private String erpNarration;
    private LocalDate erpDate;

    public static Builder builder() {
        return new Builder();
    }

    public String getExceptionType() {
        return exceptionType;
    }

    public void setExceptionType(String exceptionType) {
        this.exceptionType = exceptionType;
    }

    public String getDirection() {
        return direction;
    }

    public void setDirection(String direction) {
        this.direction = direction;
    }

    public String getBankTransactionId() {
        return bankTransactionId;
    }

    public void setBankTransactionId(String bankTransactionId) {
        this.bankTransactionId = bankTransactionId;
    }

    public BigDecimal getBankAmount() {
        return bankAmount;
    }

    public void setBankAmount(BigDecimal bankAmount) {
        this.bankAmount = bankAmount;
    }

    public String getBankNarration() {
        return bankNarration;
    }

    public void setBankNarration(String bankNarration) {
        this.bankNarration = bankNarration;
    }

    public LocalDate getBankDate() {
        return bankDate;
    }

    public void setBankDate(LocalDate bankDate) {
        this.bankDate = bankDate;
    }

    public Integer getLoanPaymentId() {
        return loanPaymentId;
    }

    public void setLoanPaymentId(Integer loanPaymentId) {
        this.loanPaymentId = loanPaymentId;
    }

    public BigDecimal getErpAmount() {
        return erpAmount;
    }

    public void setErpAmount(BigDecimal erpAmount) {
        this.erpAmount = erpAmount;
    }

    public String getErpNarration() {
        return erpNarration;
    }

    public void setErpNarration(String erpNarration) {
        this.erpNarration = erpNarration;
    }

    public LocalDate getErpDate() {
        return erpDate;
    }

    public void setErpDate(LocalDate erpDate) {
        this.erpDate = erpDate;
    }

    public static class Builder {
        private final ReconciliationException value = new ReconciliationException();

        public Builder exceptionType(String exceptionType) {
            value.setExceptionType(exceptionType);
            return this;
        }

        public Builder direction(String direction) {
            value.setDirection(direction);
            return this;
        }

        public Builder bankTransactionId(String bankTransactionId) {
            value.setBankTransactionId(bankTransactionId);
            return this;
        }

        public Builder bankAmount(BigDecimal bankAmount) {
            value.setBankAmount(bankAmount);
            return this;
        }

        public Builder bankNarration(String bankNarration) {
            value.setBankNarration(bankNarration);
            return this;
        }

        public Builder bankDate(LocalDate bankDate) {
            value.setBankDate(bankDate);
            return this;
        }

        public Builder loanPaymentId(Integer loanPaymentId) {
            value.setLoanPaymentId(loanPaymentId);
            return this;
        }

        public Builder erpAmount(BigDecimal erpAmount) {
            value.setErpAmount(erpAmount);
            return this;
        }

        public Builder erpNarration(String erpNarration) {
            value.setErpNarration(erpNarration);
            return this;
        }

        public Builder erpDate(LocalDate erpDate) {
            value.setErpDate(erpDate);
            return this;
        }

        public ReconciliationException build() {
            return value;
        }
    }
}
