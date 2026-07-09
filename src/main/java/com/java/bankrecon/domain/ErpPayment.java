package com.java.bankrecon.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Represents a loan repayment (or, when debit-checking is enabled, a
 * disbursement/expense/withdrawal) recorded by a credit officer in the
 * Django ERP. Fetched over HTTP from Django's internal API — these are
 * what we match against the bank statement.
 */
public class ErpPayment {
    private Integer paymentId;
    private BigDecimal amount;
    private String narration;
    private LocalDate paymentDate;
    private String officerName;
    private String loanNumber;

    /**
     * The bank transfer/mobile-money reference the cashier or credit officer
     * typed in at the point of payment (required in the ERP for
     * bank_transfer/mobile_money payment modes). Officers are instructed to
     * copy anything identifiable off the bank receipt here — a transaction
     * number, a narration fragment, whatever they can pick out — specifically
     * so this field can be matched against the real bank statement.
     */
    private String bankReference;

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

    public String getBankReference() {
        return bankReference;
    }

    public void setBankReference(String bankReference) {
        this.bankReference = bankReference;
    }
}
