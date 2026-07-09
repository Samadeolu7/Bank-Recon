package com.java.bankrecon.dto;

import java.util.List;

/**
 * Request body sent by Django's StatementUploadView to
 * POST /api/internal/bank-feed/ingest-and-match
 *
 * Django owns all persistence (bank transactions, ERP payments, results) and
 * gathers both sides of the reconciliation before calling this endpoint —
 * Bank-Recon has no database and makes no outbound calls of its own; it is a
 * pure request-in, response-out matching computation.
 */
public class IngestAndMatchRequest {
    private Integer reconciliationId;
    private Integer bankAccountId;
    private String reconciliationDate;   // "YYYY-MM-DD"
    private Boolean includeDebits;       // opt-in: also reconcile withdrawals/disbursements/charges
    private List<RawBankTransaction> bankTransactions;
    private List<RawErpPayment> erpCreditPayments;
    private List<RawErpPayment> erpDebitPayments;  // null unless includeDebits is true

    public IngestAndMatchRequest() {
    }

    public Integer getReconciliationId() {
        return reconciliationId;
    }

    public void setReconciliationId(Integer reconciliationId) {
        this.reconciliationId = reconciliationId;
    }

    public Integer getBankAccountId() {
        return bankAccountId;
    }

    public void setBankAccountId(Integer bankAccountId) {
        this.bankAccountId = bankAccountId;
    }

    public String getReconciliationDate() {
        return reconciliationDate;
    }

    public void setReconciliationDate(String reconciliationDate) {
        this.reconciliationDate = reconciliationDate;
    }

    public Boolean getIncludeDebits() {
        return includeDebits;
    }

    public void setIncludeDebits(Boolean includeDebits) {
        this.includeDebits = includeDebits;
    }

    public List<RawBankTransaction> getBankTransactions() {
        return bankTransactions;
    }

    public void setBankTransactions(List<RawBankTransaction> bankTransactions) {
        this.bankTransactions = bankTransactions;
    }

    public List<RawErpPayment> getErpCreditPayments() {
        return erpCreditPayments;
    }

    public void setErpCreditPayments(List<RawErpPayment> erpCreditPayments) {
        this.erpCreditPayments = erpCreditPayments;
    }

    public List<RawErpPayment> getErpDebitPayments() {
        return erpDebitPayments;
    }

    public void setErpDebitPayments(List<RawErpPayment> erpDebitPayments) {
        this.erpDebitPayments = erpDebitPayments;
    }
}
