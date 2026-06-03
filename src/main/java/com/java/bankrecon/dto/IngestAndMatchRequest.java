package com.java.bankrecon.dto;

import java.util.List;

/**
 * Request body sent by Django's StatementUploadView to
 * POST /api/internal/bank-feed/ingest-and-match
 */
public class IngestAndMatchRequest {
    private Integer reconciliationId;
    private Integer bankAccountId;
    private String reconciliationDate;   // "YYYY-MM-DD"
    private List<RawBankTransaction> transactions;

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

    public List<RawBankTransaction> getTransactions() {
        return transactions;
    }

    public void setTransactions(List<RawBankTransaction> transactions) {
        this.transactions = transactions;
    }
}
