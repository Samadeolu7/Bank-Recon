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
}
