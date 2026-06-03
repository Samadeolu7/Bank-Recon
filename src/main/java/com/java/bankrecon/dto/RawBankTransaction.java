package com.java.bankrecon.dto;

/**
 * A single bank transaction as parsed from the First Bank CSV by Django.
 * Part of the IngestAndMatchRequest payload.
 */
public class RawBankTransaction {
    private String bankRef;
    private String valueDate;   // ISO date string "YYYY-MM-DD"
    private String narration;
    private String direction;   // "CREDIT" or "DEBIT"
    private String amount;      // Decimal string e.g. "12500.00"
    private String balanceAfter;

    public RawBankTransaction() {
    }

    public String getBankRef() {
        return bankRef;
    }

    public void setBankRef(String bankRef) {
        this.bankRef = bankRef;
    }

    public String getValueDate() {
        return valueDate;
    }

    public void setValueDate(String valueDate) {
        this.valueDate = valueDate;
    }

    public String getNarration() {
        return narration;
    }

    public void setNarration(String narration) {
        this.narration = narration;
    }

    public String getDirection() {
        return direction;
    }

    public void setDirection(String direction) {
        this.direction = direction;
    }

    public String getAmount() {
        return amount;
    }

    public void setAmount(String amount) {
        this.amount = amount;
    }

    public String getBalanceAfter() {
        return balanceAfter;
    }

    public void setBalanceAfter(String balanceAfter) {
        this.balanceAfter = balanceAfter;
    }
}
