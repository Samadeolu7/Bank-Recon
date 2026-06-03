package com.java.bankrecon.matching;


import com.java.bankrecon.domain.BankTransaction;
import com.java.bankrecon.domain.Direction;
import com.java.bankrecon.domain.ErpPayment;
import com.java.bankrecon.domain.ReconciliationException;
import com.java.bankrecon.domain.ReconciliationOutcome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class TransactionMatcher {

        private static final Logger log = LoggerFactory.getLogger(TransactionMatcher.class);

    private final ExactAmountDateMatcher exactMatcher;
    private final FuzzyReferenceMatcher referenceMatcher;
    private final ToleranceMatcher toleranceMatcher;
    private final MatchScorer scorer;

        public TransactionMatcher(ExactAmountDateMatcher exactMatcher,
                                                          FuzzyReferenceMatcher referenceMatcher,
                                                          ToleranceMatcher toleranceMatcher,
                                                          MatchScorer scorer) {
                this.exactMatcher = exactMatcher;
                this.referenceMatcher = referenceMatcher;
                this.toleranceMatcher = toleranceMatcher;
                this.scorer = scorer;
        }

    @Value("${matching.high-confidence-threshold:90}")
    private int highThreshold;

    /**
     * Reconciles a list of bank transactions against a list of ERP payments
     * for a specific date. Returns matched pairs and unmatched items on both sides.
     */
    public ReconciliationOutcome reconcile(List<BankTransaction> bankTransactions,
                                           List<ErpPayment> erpPayments,
                                           LocalDate date) {

        // Only consider credits from the bank — those are what loan repayments look like
        List<BankTransaction> bankCredits = bankTransactions.stream()
                .filter(tx -> Direction.CREDIT == tx.getDirection())
                .collect(Collectors.toList());

        Set<String> matchedBankRefs = new HashSet<>();
        Set<Integer> matchedErpIds  = new HashSet<>();
        List<ReconciliationException> exceptions = new ArrayList<>();

        // For each ERP payment, find the best matching bank credit
        for (ErpPayment erpPayment : erpPayments) {
            MatchResult best = bankCredits.stream()
                    .filter(tx -> !matchedBankRefs.contains(tx.getBankRef()))
                    .map(tx -> scorer.scoreErpVsBank(erpPayment, tx))
                    .max(Comparator.comparing(MatchResult::getScore))
                    .orElse(null);

            if (best != null && best.getScore() >= highThreshold) {
                // Confirmed match
                matchedBankRefs.add(best.getBankTransaction().getBankRef());
                matchedErpIds.add(erpPayment.getPaymentId());
                log.debug("Matched ERP payment {} to bank tx {} (score {})",
                        erpPayment.getPaymentId(), best.getBankTransaction().getBankRef(),
                        best.getScore());
            } else {
                // ERP payment with no bank match — this is the accountability alert
                // "Officer recorded ₦50,000 but it does not appear in the bank statement"
                String narration = erpPayment.getNarration();
                if (erpPayment.getOfficerName() != null && !erpPayment.getOfficerName().isBlank()) {
                    narration = narration + " | Officer: " + erpPayment.getOfficerName();
                }
                exceptions.add(ReconciliationException.builder()
                        .exceptionType("erp_only")
                        .loanPaymentId(erpPayment.getPaymentId())
                        .erpAmount(erpPayment.getAmount())
                        .erpNarration(narration)
                        .erpDate(erpPayment.getPaymentDate())
                        .build());
            }
        }

        // Bank credits with no matching ERP payment — unidentified deposits
        bankCredits.stream()
                .filter(tx -> !matchedBankRefs.contains(tx.getBankRef()))
                .forEach(tx -> exceptions.add(ReconciliationException.builder()
                        .exceptionType("bank_only")
                        .bankTransactionId(tx.getId() != null ? tx.getId().toString() : null)
                        .bankAmount(tx.getAmount())
                        .bankNarration(tx.getNarration())
                        .bankDate(tx.getValueDate())
                        .build()));

        return ReconciliationOutcome.builder()
                .matchedCount(matchedErpIds.size())
                .unmatchedBankCount((int) exceptions.stream()
                        .filter(e -> "bank_only".equals(e.getExceptionType())).count())
                .unmatchedErpCount((int) exceptions.stream()
                        .filter(e -> "erp_only".equals(e.getExceptionType())).count())
                .exceptions(exceptions)
                .build();
    }
}

