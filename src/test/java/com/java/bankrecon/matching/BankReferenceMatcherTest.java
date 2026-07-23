package com.java.bankrecon.matching;

import com.java.bankrecon.domain.BankTransaction;
import com.java.bankrecon.domain.Direction;
import com.java.bankrecon.domain.ErpPayment;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BankReferenceMatcherTest {

    private final BankReferenceMatcher matcher = new BankReferenceMatcher();

    private ErpPayment erpWithReference(String bankReference) {
        ErpPayment erp = new ErpPayment();
        erp.setBankReference(bankReference);
        return erp;
    }

    private BankTransaction bankTx(String bankRef, String narration) {
        BankTransaction tx = new BankTransaction();
        tx.setBankRef(bankRef);
        tx.setNarration(narration);
        tx.setAmount(BigDecimal.TEN);
        tx.setDirection(Direction.CREDIT);
        return tx;
    }

    @Test
    void scoresZeroWhenErpHasNoBankReference() {
        ErpPayment erp = erpWithReference(null);
        BankTransaction tx = bankTx("REF12345", "some narration");
        assertEquals(0, matcher.score(erp, tx));
    }

    @Test
    void scoresHighWhenWholeReferenceAppearsVerbatimInBankRef() {
        ErpPayment erp = erpWithReference("Ref002275582260");
        BankTransaction tx = bankTx("Ref002275582260", "FIP CHARGES");
        assertEquals(80, matcher.score(erp, tx));
    }

    @Test
    void scoresHighWhenWholeReferenceAppearsVerbatimInNarration_caseInsensitive() {
        ErpPayment erp = erpWithReference("ref002275582260");
        BankTransaction tx = bankTx(null, "FIP CHARGES Ref002275582260");
        assertEquals(80, matcher.score(erp, tx));
    }

    @Test
    void scoresPartialWhenOnlyATokenWithinTheReferenceMatches() {
        // Officer typed extra text (a name) alongside the actual reference token.
        ErpPayment erp = erpWithReference("Adeyemi transfer 2072236482407776256");
        BankTransaction tx = bankTx(
                "MIT|TMP|APT00003260701083051164087306098|2072236482407776256_CREDIT_0",
                "Transfer from OLOLADE AYODEJI YUSUF"
        );
        assertEquals(60, matcher.score(erp, tx));
    }

    @Test
    void scoresZeroWhenNothingMatches() {
        ErpPayment erp = erpWithReference("totally-unrelated-code-999999");
        BankTransaction tx = bankTx("REF12345", "some narration");
        assertEquals(0, matcher.score(erp, tx));
    }

    @Test
    void ignoresShortReferencesToAvoidFalsePositives() {
        // A 4-char reference is below the whole-match length floor, and also
        // too short to be picked up by the 5+ char token pattern.
        ErpPayment erp = erpWithReference("1234");
        BankTransaction tx = bankTx("XYZ-1234-ABC", "narration containing 1234 by coincidence");
        assertEquals(0, matcher.score(erp, tx));
    }

    @Test
    void structuralBoilerplateTokenNeverCountsAsAReferenceHit() {
        // Found live: "CPWInward" (the inward-transfer channel prefix,
        // present in nearly EVERY CPW narration on the feed) satisfied the
        // plain 5+-char token rule between two completely unrelated
        // customers' transactions — payment K's reference vs customer O's
        // bank line — and its 60 points pushed an amount+date coincidence
        // over the HIGH auto-commit threshold. Only transaction-specific
        // tokens (digit-dominant ids, customer names) may count.
        ErpPayment erp = erpWithReference("CPWInward:100004260723122054166143557574/KELECHI L");
        BankTransaction tx = bankTx(
                null, "CPWInward:100004260720121842165864223954/OMOTOLANI Ref100233748250");
        assertEquals(0, matcher.score(erp, tx));
    }

    @Test
    void customerNameTokenStillCountsAsAReferenceHit() {
        // The digit-dominant/stopword filter must NOT break the legitimate
        // case it coexists with: an officer typing the customer's name as
        // the reference, with that name genuinely present in the narration.
        ErpPayment erp = erpWithReference("CPWInward:999999999999/KELECHI L");
        BankTransaction tx = bankTx(
                null, "CPWInward:100004260723122054166143557574/KELECHI L Ref100236583083");
        assertEquals(60, matcher.score(erp, tx));
    }

    @Test
    void digitDominantIdTokenStillCountsAsAReferenceHit() {
        ErpPayment erp = erpWithReference("some note 100004260723122054166143557574");
        BankTransaction tx = bankTx(
                null, "CPWInward:100004260723122054166143557574/KELECHI L");
        assertEquals(60, matcher.score(erp, tx));
    }

    @Test
    void bankLineReferenceFoundInsideErpNarrationCountsAsAReferenceHit() {
        // The reverse direction: no "| Ref:" segment on the ERP side at all
        // (bankReference null), but the bank line's own reference token
        // appears verbatim in the ERP description — found live: "Bank
        // Payment: EXP-2026-000018 - FIP CHARGES Ref002278932824" against
        // bank line "FIP CHARGES Ref002278932824".
        ErpPayment erp = new ErpPayment();
        erp.setBankReference(null);
        erp.setNarration("Bank Payment: EXP-2026-000018 - FIP CHARGES Ref002278932824");
        BankTransaction tx = bankTx(null, "FIP CHARGES Ref002278932824");
        assertEquals(60, matcher.score(erp, tx));
    }

    @Test
    void bankLineTokenMustBeDigitDominantForTheReverseDirection() {
        // A short alpha word ("CHARGES") shared by coincidence must not
        // count going in reverse either — only real id fragments do.
        ErpPayment erp = new ErpPayment();
        erp.setBankReference(null);
        erp.setNarration("Bank Payment: unrelated entry entirely");
        BankTransaction tx = bankTx(null, "FIP CHARGES Ref002278932824");
        assertEquals(0, matcher.score(erp, tx));
    }
}
