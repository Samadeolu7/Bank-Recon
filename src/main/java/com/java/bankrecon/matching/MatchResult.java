package com.java.bankrecon.matching;

import com.java.bankrecon.domain.BankTransaction;
import com.java.bankrecon.domain.MatchConfidence;
import lombok.Builder;
import lombok.Data;

/**
 * The score result of matching a single bank transaction candidate
 * against an ERP payment. Used internally by MatchScorer and TransactionMatcher.
 */
@Data
@Builder
public class MatchResult {
    private BankTransaction bankTransaction;
    private int score;
    private MatchConfidence confidence;
}
