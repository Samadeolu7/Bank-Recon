package com.java.bankrecon.dto;

/**
 * A single ERP-recorded payment as sent by Django. Java used to fetch these
 * itself over HTTP (DjangoErpPaymentClient); now Django gathers everything
 * up front and sends both sides of the reconciliation in one request, so
 * Bank-Recon has zero outbound dependencies of its own.
 */
public class RawErpPayment {
    private Integer paymentId;
    private String amount;       // Decimal string e.g. "12500.00"
    private String narration;
    private String paymentDate;  // ISO date string "YYYY-MM-DD"
    private String officerName;
    private String loanNumber;
    private String bankReference;

    public RawErpPayment() {
    }

    public Integer getPaymentId() {
        return paymentId;
    }

    public void setPaymentId(Integer paymentId) {
        this.paymentId = paymentId;
    }

    public String getAmount() {
        return amount;
    }

    public void setAmount(String amount) {
        this.amount = amount;
    }

    public String getNarration() {
        return narration;
    }

    public void setNarration(String narration) {
        this.narration = narration;
    }

    public String getPaymentDate() {
        return paymentDate;
    }

    public void setPaymentDate(String paymentDate) {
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
