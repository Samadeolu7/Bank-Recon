package com.java.bankrecon.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * A single bank statement line, for the duration of one reconciliation
 * request. Bank-Recon has no database of its own — Django is the only
 * system that persists bank transactions (banks.BankFeedTransaction);
 * this is a plain in-memory value object built from the request payload
 * and discarded once the response is sent. `id` is whatever identifier
 * Django used for its own stored row, echoed back unchanged in match
 * results and exceptions so Django knows which record to update.
 */
public class BankTransaction {

    private String id;
    private String bankRef;
    private BigDecimal amount;
    private LocalDate valueDate;
    private Direction direction;
    private String narration;
    private BigDecimal balanceAfter;

    public BankTransaction() {
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getBankRef() {
        return bankRef;
    }

    public void setBankRef(String bankRef) {
        this.bankRef = bankRef;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public LocalDate getValueDate() {
        return valueDate;
    }

    public void setValueDate(LocalDate valueDate) {
        this.valueDate = valueDate;
    }

    public Direction getDirection() {
        return direction;
    }

    public void setDirection(Direction direction) {
        this.direction = direction;
    }

    public String getNarration() {
        return narration;
    }

    public void setNarration(String narration) {
        this.narration = narration;
    }

    public BigDecimal getBalanceAfter() {
        return balanceAfter;
    }

    public void setBalanceAfter(BigDecimal balanceAfter) {
        this.balanceAfter = balanceAfter;
    }
}
