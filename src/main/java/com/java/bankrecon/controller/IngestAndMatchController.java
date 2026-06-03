package com.java.bankrecon.controller;

import com.java.bankrecon.domain.BankTransaction;
import com.java.bankrecon.domain.Direction;
import com.java.bankrecon.domain.ErpPayment;
import com.java.bankrecon.domain.ReconciliationOutcome;
import com.java.bankrecon.dto.IngestAndMatchRequest;
import com.java.bankrecon.dto.RawBankTransaction;
import com.java.bankrecon.matching.TransactionMatcher;
import com.java.bankrecon.repository.BankTransactionRepository;
import com.java.bankrecon.repository.ErpPaymentReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/api/internal/bank-feed")
public class IngestAndMatchController {

        private static final Logger log = LoggerFactory.getLogger(IngestAndMatchController.class);

    private final BankTransactionRepository bankTxRepository;
    private final TransactionMatcher matcher;
    private final ErpPaymentReader erpPaymentReader;

        public IngestAndMatchController(BankTransactionRepository bankTxRepository,
                                                                        TransactionMatcher matcher,
                                                                        ErpPaymentReader erpPaymentReader) {
                this.bankTxRepository = bankTxRepository;
                this.matcher = matcher;
                this.erpPaymentReader = erpPaymentReader;
        }

    @PostMapping("/ingest-and-match")
    public ResponseEntity<ReconciliationOutcome> ingestAndMatch(
            @RequestBody IngestAndMatchRequest request) {

        String reconciliationId = String.valueOf(request.getReconciliationId());
        LocalDate reconciliationDate = LocalDate.parse(request.getReconciliationDate());

        log.info("[{}] Ingesting {} bank transactions for account {} on {}",
                reconciliationId, request.getTransactions().size(),
                request.getBankAccountId(), reconciliationDate);

        // Step 1: Save bank transactions (with dedup)
        List<BankTransaction> saved = ingestTransactions(
                request.getTransactions(), request.getBankAccountId());

        log.info("[{}] Saved {} new transactions ({} duplicates skipped)",
                reconciliationId, saved.size(),
                request.getTransactions().size() - saved.size());

        // Step 2: Read what the ERP recorded for this date
        List<ErpPayment> erpPayments = erpPaymentReader.fetchForDate(
                request.getBankAccountId(), reconciliationDate);

        log.info("[{}] Found {} ERP payments to match against",
                reconciliationId, erpPayments.size());

        // Step 3: Run matching ??? compare bank credits vs ERP payments
        ReconciliationOutcome outcome = matcher.reconcile(
                saved, erpPayments, reconciliationDate);

        log.info("[{}] Matching complete ??? {} matched, {} bank-only, {} ERP-only",
                reconciliationId, outcome.getMatchedCount(),
                outcome.getUnmatchedBankCount(), outcome.getUnmatchedErpCount());

        // Return synchronously ??? Django reads the response body directly
        return ResponseEntity.ok(outcome);
    }

    private List<BankTransaction> ingestTransactions(
            List<RawBankTransaction> raw, Integer bankAccountId) {

        List<BankTransaction> saved = new ArrayList<>();
        for (RawBankTransaction r : raw) {
            if (r.getBankRef() == null || r.getBankRef().isBlank()) continue;
            if (bankTxRepository.existsByBankAccountIdAndBankRef(bankAccountId, r.getBankRef())) {
                continue; // dedup ??? already stored from a previous upload
            }
            BankTransaction tx = mapToEntity(r, bankAccountId);
            try {
                saved.add(bankTxRepository.save(tx));
            } catch (DataIntegrityViolationException e) {
                log.debug("Duplicate transaction skipped (race condition): {}", r.getBankRef());
            }
        }
        return saved;
    }

    private BankTransaction mapToEntity(RawBankTransaction r, Integer bankAccountId) {
        BankTransaction tx = new BankTransaction();
        tx.setBankRef(r.getBankRef());
        tx.setBankAccountId(bankAccountId);
        tx.setNarration(r.getNarration());
        tx.setDirection("CREDIT".equalsIgnoreCase(r.getDirection()) ? Direction.CREDIT : Direction.DEBIT);
        tx.setAmount(r.getAmount() != null ? new BigDecimal(r.getAmount()) : BigDecimal.ZERO);
        tx.setValueDate(r.getValueDate() != null ? LocalDate.parse(r.getValueDate()) : null);
        tx.setBalanceAfter(r.getBalanceAfter() != null && !r.getBalanceAfter().isBlank()
                ? new BigDecimal(r.getBalanceAfter()) : null);
        tx.setMatched(false);
        return tx;
    }
}

