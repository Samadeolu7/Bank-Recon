package com.java.bankrecon.domain;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Represents a loan repayment recorded by a credit officer in the Django ERP.
 * Read via JDBC from phoenix_db — these are what we match against bank credits.
 */
@Data
@NoArgsConstructor
public class ErpPayment {
    private Integer paymentId;
    private BigDecimal amount;
    private String narration;
    private LocalDate paymentDate;
    private String officerName;
    private String loanNumber;
}
