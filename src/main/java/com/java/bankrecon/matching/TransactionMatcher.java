package com.java.bankrecon.matching;


import com.java.bankrecon.domain.BankTransaction;
import com.java.bankrecon.domain.Direction;
import com.java.bankrecon.domain.ErpPayment;
import com.java.bankrecon.domain.MatchConfidence;
import com.java.bankrecon.domain.MatchedPair;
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

    private final MatchScorer scorer;
    private final ToleranceMatcher toleranceMatcher;
    private final BankReferenceMatcher bankReferenceMatcher;

        public TransactionMatcher(MatchScorer scorer,
                                   ToleranceMatcher toleranceMatcher,
                                   BankReferenceMatcher bankReferenceMatcher) {
                this.scorer = scorer;
                this.toleranceMatcher = toleranceMatcher;
                this.bankReferenceMatcher = bankReferenceMatcher;
        }

    @Value("${matching.high-confidence-threshold:90}")
    private int highThreshold;

    /**
     * Reconciles bank transactions against ERP payments for a specific date.
     * Credit-side reconciliation (loan repayments vs. bank credits) always
     * runs. Debit-side reconciliation (disbursements/expenses/withdrawals vs.
     * bank debits) only runs when erpDebitPayments is non-null — most
     * reconciliations only care about incoming payments, so it's opt-in.
     *
     * Bank-Recon has no database of its own: bankTransactions is exactly the
     * candidate pool Django decided to send (already deduplicated and
     * filtered to unmatched rows on its side) — this method neither reads
     * nor writes any persistent state, it only computes matches/exceptions
     * for Django to persist.
     *
     * @param erpDebitPayments pass null to skip debit-side reconciliation entirely
     */
    public ReconciliationOutcome reconcile(List<BankTransaction> bankTransactions,
                                           List<ErpPayment> erpCreditPayments,
                                           List<ErpPayment> erpDebitPayments,
                                           LocalDate date) {

        List<BankTransaction> bankCredits = byDirection(bankTransactions, Direction.CREDIT);
        SideResult creditResult = reconcileSide(bankCredits, erpCreditPayments, "CREDIT");

        List<MatchedPair> matches = new ArrayList<>(creditResult.matches);
        List<ReconciliationException> exceptions = new ArrayList<>(creditResult.exceptions);
        int matchedCount = creditResult.matchedCount;
        int unmatchedBankCount = creditResult.unmatchedBankCount;
        int unmatchedErpCount = creditResult.unmatchedErpCount;

        if (erpDebitPayments != null) {
            List<BankTransaction> bankDebits = byDirection(bankTransactions, Direction.DEBIT);
            SideResult debitResult = reconcileSide(bankDebits, erpDebitPayments, "DEBIT");
            matches.addAll(debitResult.matches);
            exceptions.addAll(debitResult.exceptions);
            matchedCount += debitResult.matchedCount;
            unmatchedBankCount += debitResult.unmatchedBankCount;
            unmatchedErpCount += debitResult.unmatchedErpCount;
        }

        log.info("Reconciliation for {}: {} matched, {} bank-only, {} erp-only ({})",
                date, matchedCount, unmatchedBankCount, unmatchedErpCount,
                erpDebitPayments != null ? "credit+debit" : "credit only");

        return ReconciliationOutcome.builder()
                .matchedCount(matchedCount)
                .unmatchedBankCount(unmatchedBankCount)
                .unmatchedErpCount(unmatchedErpCount)
                .matches(matches)
                .exceptions(exceptions)
                .build();
    }

    /**
     * Matches one side (credit or debit) of the bank statement against the
     * corresponding ERP records. For each ERP record, finds the best-scoring
     * not-yet-claimed bank transaction; anything left unclaimed on either
     * side becomes an exception tagged with which direction it came from.
     */
    private SideResult reconcileSide(List<BankTransaction> bankSide,
                                      List<ErpPayment> erpSide,
                                      String direction) {

        Set<String> matchedBankRefs = new HashSet<>();
        Set<Integer> matchedErpIds  = new HashSet<>();
        List<MatchedPair> matches = new ArrayList<>();
        List<ReconciliationException> exceptions = new ArrayList<>();

        for (ErpPayment erpPayment : erpSide) {
            // Shortlist first, score second: most of a statement's bank
            // transactions have nothing to do with any given ERP payment, and
            // the full scorer's Levenshtein narration comparison is the
            // expensive part of this loop. Only pairs with a plausible amount
            // (exact or within tolerance) — or a strong reference hit despite
            // the amount not lining up — go through full scoring.
            List<BankTransaction> shortlist = bankSide.stream()
                    .filter(tx -> !matchedBankRefs.contains(tx.getBankRef()))
                    .filter(tx -> isPlausibleCandidate(erpPayment, tx))
                    .collect(Collectors.toList());

            // A genuine whole bank-reference match is chosen over a higher
            // raw score with no reference signal — see MatchScorer for why
            // the reference is treated as authoritative over amount+date.
            MatchResult best = shortlist.stream()
                    .map(tx -> scorer.scoreErpVsBank(erpPayment, tx))
                    .max(Comparator.comparing(MatchResult::isReferenceWholeMatch)
                            .thenComparing(MatchResult::getScore))
                    .orElse(null);

            if (best != null && best.getScore() >= highThreshold) {
                BankTransaction matchedTx = best.getBankTransaction();
                matchedBankRefs.add(matchedTx.getBankRef());
                matchedErpIds.add(erpPayment.getPaymentId());

                matches.add(MatchedPair.builder()
                        .bankTransactionId(matchedTx.getId())
                        .erpPaymentId(erpPayment.getPaymentId())
                        .confidence(MatchConfidence.HIGH.name())
                        .direction(direction)
                        .build());

                log.debug("Matched ERP payment {} to bank tx {} (score {}, {})",
                        erpPayment.getPaymentId(), matchedTx.getBankRef(),
                        best.getScore(), direction);
            } else {
                // ERP payment with no bank match — this is the accountability alert
                // "Officer recorded ₦50,000 but it does not appear in the bank statement"
                String narration = erpPayment.getNarration();
                if (erpPayment.getOfficerName() != null && !erpPayment.getOfficerName().isBlank()) {
                    narration = narration + " | Officer: " + erpPayment.getOfficerName();
                }
                exceptions.add(ReconciliationException.builder()
                        .exceptionType("erp_only")
                        .direction(direction)
                        .loanPaymentId(erpPayment.getPaymentId())
                        .erpAmount(erpPayment.getAmount())
                        .erpNarration(narration)
                        .erpDate(erpPayment.getPaymentDate())
                        .build());
            }
        }

        // Bank transactions on this side with no matching ERP record
        bankSide.stream()
                .filter(tx -> !matchedBankRefs.contains(tx.getBankRef()))
                .forEach(tx -> exceptions.add(ReconciliationException.builder()
                        .exceptionType("bank_only")
                        .direction(direction)
                        .bankTransactionId(tx.getId())
                        .bankAmount(tx.getAmount())
                        .bankNarration(tx.getNarration())
                        .bankDate(tx.getValueDate())
                        .build()));

        int unmatchedBank = (int) exceptions.stream()
                .filter(e -> "bank_only".equals(e.getExceptionType())).count();
        int unmatchedErp = (int) exceptions.stream()
                .filter(e -> "erp_only".equals(e.getExceptionType())).count();

        return new SideResult(matchedErpIds.size(), unmatchedBank, unmatchedErp, matches, exceptions);
    }

    /**
     * Cheap pre-check deciding whether a pair is even worth full scoring.
     * Amount tolerance is O(1); the bank-reference check is a plain
     * substring search — both far cheaper than FuzzyReferenceMatcher's
     * Levenshtein comparison, which is what this shortlist exists to avoid
     * running on every single ERP×bank pair.
     */
    private boolean isPlausibleCandidate(ErpPayment erp, BankTransaction bank) {
        if (bank.getAmount() != null && erp.getAmount() != null
                && (bank.getAmount().compareTo(erp.getAmount()) == 0
                    || toleranceMatcher.isWithinTolerance(bank.getAmount(), erp.getAmount()))) {
            return true;
        }
        // Amount doesn't line up, but a strong bank-reference hit is still
        // reason enough to consider this pair (e.g. a bank charge shaved
        // a few naira off, or the ERP amount is a partial/adjusted figure).
        return bankReferenceMatcher.score(erp, bank) > 0;
    }

    private List<BankTransaction> byDirection(List<BankTransaction> transactions, Direction direction) {
        return transactions.stream()
                .filter(tx -> direction == tx.getDirection())
                .collect(Collectors.toList());
    }

    private record SideResult(int matchedCount,
                               int unmatchedBankCount,
                               int unmatchedErpCount,
                               List<MatchedPair> matches,
                               List<ReconciliationException> exceptions) {
    }
}
