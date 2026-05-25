package com.java.bankrecon.domain;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * The result of a reconciliation run — returned synchronously to Django.
 * Field names match what Django's StatementUploadView reads from outcome.get(...).
 */
@Data
@Builder
public class ReconciliationOutcome {
    private int matchedCount;
    private int unmatchedBankCount;   // In bank, not in ERP — unidentified deposits
    private int unmatchedErpCount;    // In ERP, not in bank — officer may have lied
    private List<ReconciliationException> exceptions;
}

