package com.java.bankrecon.controller;

import com.java.bankrecon.domain.BankTransaction;
import com.java.bankrecon.domain.Direction;
import com.java.bankrecon.domain.ErpPayment;
import com.java.bankrecon.domain.ReconciliationOutcome;
import com.java.bankrecon.dto.IngestAndMatchRequest;
import com.java.bankrecon.dto.RawBankTransaction;
import com.java.bankrecon.dto.RawErpPayment;
import com.java.bankrecon.matching.TransactionMatcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * The entire Bank-Recon service in one endpoint: pure computation, no
 * database, no outbound calls. Django gathers both sides of the
 * reconciliation (its own stored bank transactions and its own ERP payment
 * records) and sends everything here in one request; this controller maps
 * the wire DTOs into the matcher's domain types, runs the matching engine,
 * and returns matches/exceptions for Django to persist.
 */
@RestController
@RequestMapping("/api/internal/bank-feed")
public class IngestAndMatchController {

    private static final Logger log = LoggerFactory.getLogger(IngestAndMatchController.class);

    private final TransactionMatcher matcher;

    public IngestAndMatchController(TransactionMatcher matcher) {
        this.matcher = matcher;
    }

    @PostMapping("/ingest-and-match")
    public ResponseEntity<ReconciliationOutcome> ingestAndMatch(
            @RequestBody IngestAndMatchRequest request) {

        String reconciliationId = String.valueOf(request.getReconciliationId());
        LocalDate reconciliationDate = LocalDate.parse(request.getReconciliationDate());
        boolean includeDebits = Boolean.TRUE.equals(request.getIncludeDebits());

        List<BankTransaction> bankTransactions = toBankTransactions(request.getBankTransactions());
        List<ErpPayment> erpCreditPayments = toErpPayments(request.getErpCreditPayments());
        List<ErpPayment> erpDebitPayments = includeDebits
                ? toErpPayments(request.getErpDebitPayments())
                : null;

        log.info("[{}] Matching {} bank transactions against {} ERP credit payments{} for account {} on {}",
                reconciliationId, bankTransactions.size(), erpCreditPayments.size(),
                includeDebits ? " and " + erpDebitPayments.size() + " ERP debit records" : "",
                request.getBankAccountId(), reconciliationDate);

        ReconciliationOutcome outcome = matcher.reconcile(
                bankTransactions, erpCreditPayments, erpDebitPayments, reconciliationDate);

        log.info("[{}] Matching complete — {} matched, {} bank-only, {} ERP-only",
                reconciliationId, outcome.getMatchedCount(),
                outcome.getUnmatchedBankCount(), outcome.getUnmatchedErpCount());

        return ResponseEntity.ok(outcome);
    }

    private List<BankTransaction> toBankTransactions(List<RawBankTransaction> raw) {
        if (raw == null) {
            return Collections.emptyList();
        }
        return raw.stream().map(this::toBankTransaction).collect(Collectors.toList());
    }

    private BankTransaction toBankTransaction(RawBankTransaction r) {
        BankTransaction tx = new BankTransaction();
        tx.setId(r.getId());
        tx.setBankRef(r.getBankRef());
        tx.setNarration(r.getNarration());
        tx.setDirection("CREDIT".equalsIgnoreCase(r.getDirection()) ? Direction.CREDIT : Direction.DEBIT);
        tx.setAmount(r.getAmount() != null ? new BigDecimal(r.getAmount()) : BigDecimal.ZERO);
        tx.setValueDate(r.getValueDate() != null ? LocalDate.parse(r.getValueDate()) : null);
        tx.setBalanceAfter(r.getBalanceAfter() != null && !r.getBalanceAfter().isBlank()
                ? new BigDecimal(r.getBalanceAfter()) : null);
        return tx;
    }

    private List<ErpPayment> toErpPayments(List<RawErpPayment> raw) {
        if (raw == null) {
            return Collections.emptyList();
        }
        return raw.stream().map(this::toErpPayment).collect(Collectors.toList());
    }

    private ErpPayment toErpPayment(RawErpPayment r) {
        ErpPayment payment = new ErpPayment();
        payment.setPaymentId(r.getPaymentId());
        payment.setAmount(r.getAmount() != null ? new BigDecimal(r.getAmount()) : BigDecimal.ZERO);
        payment.setNarration(r.getNarration());
        payment.setPaymentDate(r.getPaymentDate() != null ? LocalDate.parse(r.getPaymentDate()) : null);
        payment.setOfficerName(r.getOfficerName());
        payment.setLoanNumber(r.getLoanNumber());
        payment.setBankReference(r.getBankReference());
        return payment;
    }
}
