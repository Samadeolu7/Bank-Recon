package com.java.bankrecon.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Represents a loan repayment recorded by a credit officer in the Django ERP.
 * Read via JDBC from phoenix_db — these are what we match against bank credits.
 */
public class ErpPayment {
    private Integer paymentId;
    private BigDecimal amount;
    private String narration;
    private LocalDate paymentDate;
    private String officerName;
    private String loanNumber;

    public ErpPayment() {
    }

    public Integer getPaymentId() {
        return paymentId;
    }

    public void setPaymentId(Integer paymentId) {
        this.paymentId = paymentId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public String getNarration() {
        return narration;
    }

    public void setNarration(String narration) {
        this.narration = narration;
    }

    public LocalDate getPaymentDate() {
        return paymentDate;
    }

    public void setPaymentDate(LocalDate paymentDate) {
        this.paymentDate = paymentDate;
    }

    public String getOfficerName() {
        return officerName;
    }

    public void setOfficerName(String officerName) {
        this.officerName = officerName;
    }

    public String getLoanNumber() {
        return loanNumber;
    }

    public void setLoanNumber(String loanNumber) {
        this.loanNumber = loanNumber;
    }
}
