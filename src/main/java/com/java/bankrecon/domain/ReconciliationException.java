package com.java.bankrecon.domain;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * A single reconciliation exception — either a bank credit with no matching ERP payment,
 * an ERP payment with no bank credit, or an amount discrepancy.
 * Serialized as JSON and returned to Django which persists it in banks_reconciliationexception.
 */
@Data
@Builder
public class ReconciliationException {
    private String exceptionType;  // "bank_only", "erp_only", "amount_diff"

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
}
