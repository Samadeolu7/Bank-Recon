package com.java.bankrecon.matching;


import com.java.bankrecon.domain.BankTransaction;
import com.java.bankrecon.domain.Direction;
import com.java.bankrecon.domain.ErpPayment;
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

    private record Candidate(ErpPayment erp, BankTransaction bank, MatchResult result) {
    }

    /**
     * Matches one side (credit or debit) of the bank statement against the
     * corresponding ERP records.
     *
     * This scores EVERY plausible (ERP payment, bank transaction) pair up
     * front into one global candidate list, sorted strongest-signal-first,
     * then assigns greedily from that list — rather than resolving each ERP
     * payment in isolation, one at a time, in whatever order Django happened
     * to send them. That per-payment ordering was itself a bug: a bank line
     * scores high purely from an exact amount+exact date coincidence (100
     * points, comfortably above the 90 high-confidence threshold) with ZERO
     * requirement that the narration/reference actually correspond — so
     * whichever ERP payment was iterated first could claim a bank line
     * before a LATER payment with a genuine, verbatim reference match ever
     * got a chance to consider it, locking that later (and provably
     * correct) payment out of its own rightful pairing and forcing it onto
     * an unrelated coincidence instead. Confirmed in production: two ₦2,000
     * loan repayments landed on each other's bank lines despite one of them
     * having an exact, unambiguous reference match sitting right there.
     *
     * Sorting the WHOLE candidate pool by (has any corroborating signal,
     * whole reference match, raw score) before assigning anything means a
     * genuine reference match always gets first claim on its bank line,
     * regardless of which ERP payment it belongs to or what order the
     * input arrived in. A pure amount+date coincidence with NO
     * corroborating signal at all is only ever trusted when it is
     * genuinely unambiguous — see the ambiguity guard below — otherwise it
     * is left open as an exception for a human to resolve, exactly like
     * any other below-threshold match.
     */
    private SideResult reconcileSide(List<BankTransaction> bankSide,
                                      List<ErpPayment> erpSide,
                                      String direction) {

        Set<String> matchedBankRefs = new HashSet<>();
        Set<Integer> matchedErpIds  = new HashSet<>();
        List<MatchedPair> matches = new ArrayList<>();
        List<ReconciliationException> exceptions = new ArrayList<>();

        // Shortlist first, score second: most of a statement's bank
        // transactions have nothing to do with any given ERP payment, and
        // the full scorer's Levenshtein narration comparison is the
        // expensive part of this loop. Only pairs with a plausible amount
        // (exact or within tolerance) — or a strong reference hit despite
        // the amount not lining up — go through full scoring. Shortlists
        // are kept per ERP payment (not just as one flat candidate list)
        // so the ambiguity guard below can ask "does THIS payment have any
        // other still-unclaimed same-amount option" without re-filtering.
        Map<Integer, List<BankTransaction>> shortlists = new HashMap<>();
        List<Candidate> allCandidates = new ArrayList<>();
        for (ErpPayment erpPayment : erpSide) {
            List<BankTransaction> shortlist = bankSide.stream()
                    .filter(tx -> isPlausibleCandidate(erpPayment, tx))
                    .collect(Collectors.toList());
            shortlists.put(erpPayment.getPaymentId(), shortlist);
            for (BankTransaction tx : shortlist) {
                allCandidates.add(new Candidate(erpPayment, tx, scorer.scoreErpVsBank(erpPayment, tx)));
            }
        }

        allCandidates.sort(
                Comparator.comparing((Candidate c) -> c.result().isHasReferenceSignal())
                        .thenComparing(c -> c.result().isReferenceWholeMatch())
                        .thenComparing(c -> c.result().getScore())
                        .reversed()
        );

        for (Candidate candidate : allCandidates) {
            int erpId = candidate.erp().getPaymentId();
            String bankRef = candidate.bank().getBankRef();
            if (matchedErpIds.contains(erpId) || matchedBankRefs.contains(bankRef)) {
                continue;
            }
            if (candidate.result().getScore() < highThreshold) {
                continue;
            }

            if (!candidate.result().isHasReferenceSignal()) {
                // Pure amount+date coincidence with nothing else identifying
                // it as THIS payment. Only trust it if no OTHER still-
                // unclaimed bank transaction in this payment's own shortlist
                // has the same amount — otherwise this is exactly the
                // several-identical-amounts-same-day shape where a bare
                // score comparison amounts to a coin flip, and confirming
                // one as HIGH would silently misfile it just like the bug
                // this closes. Left unclaimed, it surfaces as an ordinary
                // erp_only/bank_only exception pair for a human to resolve.
                long stillAvailableSameAmount = shortlists.get(erpId).stream()
                        .filter(tx -> !matchedBankRefs.contains(tx.getBankRef()))
                        .filter(tx -> tx.getAmount().compareTo(candidate.bank().getAmount()) == 0)
                        .count();
                if (stillAvailableSameAmount > 1) {
                    continue;
                }
            }

            matchedBankRefs.add(bankRef);
            matchedErpIds.add(erpId);
            matches.add(MatchedPair.builder()
                    .bankTransactionId(candidate.bank().getId())
                    .erpPaymentId(erpId)
                    .confidence(candidate.result().getConfidence().name())
                    .direction(direction)
                    .build());

            log.debug("Matched ERP payment {} to bank tx {} (score {}, {})",
                    erpId, bankRef, candidate.result().getScore(), direction);
        }

        // ERP payments left unmatched — this is the accountability alert
        // "Officer recorded ₦50,000 but it does not appear in the bank statement"
        for (ErpPayment erpPayment : erpSide) {
            if (matchedErpIds.contains(erpPayment.getPaymentId())) {
                continue;
            }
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
