package com.java.bankrecon.matching;

import com.java.bankrecon.domain.BankTransaction;
import com.java.bankrecon.domain.Direction;
import com.java.bankrecon.domain.ErpPayment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExactAmountDateMatcherTest {

    private ExactAmountDateMatcher matcher;

    @BeforeEach
    void setUp() {
        matcher = new ExactAmountDateMatcher();
        setField(matcher, "dateToleranceDays", 1);
    }

    private static void setField(Object target, String fieldName, Object value) {
        try {
            var field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    private BankTransaction bankTx(BigDecimal amount, LocalDate date) {
        BankTransaction tx = new BankTransaction();
        tx.setAmount(amount);
        tx.setValueDate(date);
        tx.setDirection(Direction.DEBIT);
        return tx;
    }

    private ErpPayment erpPayment(BigDecimal amount, LocalDate date) {
        ErpPayment erp = new ErpPayment();
        erp.setAmount(amount);
        erp.setPaymentDate(date);
        return erp;
    }

    @Test
    void scoresFullMarksForExactAmountAndExactDate() {
        LocalDate date = LocalDate.of(2026, 7, 15);
        assertEquals(100, matcher.score(bankTx(new BigDecimal("50.00"), date), erpPayment(new BigDecimal("50.00"), date)));
    }

    @Test
    void scoresLowerForExactAmountOneDayLater_stillWithinTolerance() {
        LocalDate erpDate = LocalDate.of(2026, 7, 15);
        assertEquals(80, matcher.score(bankTx(new BigDecimal("50.00"), erpDate.plusDays(1)), erpPayment(new BigDecimal("50.00"), erpDate)));
    }

    @Test
    void scoresLowerForExactAmountOneDayEarlier_stillWithinTolerance() {
        LocalDate erpDate = LocalDate.of(2026, 7, 15);
        assertEquals(80, matcher.score(bankTx(new BigDecimal("50.00"), erpDate.minusDays(1)), erpPayment(new BigDecimal("50.00"), erpDate)));
    }

    @Test
    void anExactDateMatchAlwaysOutscoresAWithinToleranceMatch() {
        // The specific invariant the production cascade depended on breaking.
        LocalDate erpDate = LocalDate.of(2026, 7, 15);
        int exactScore = matcher.score(bankTx(new BigDecimal("50.00"), erpDate), erpPayment(new BigDecimal("50.00"), erpDate));
        int withinToleranceScore = matcher.score(bankTx(new BigDecimal("50.00"), erpDate.plusDays(1)), erpPayment(new BigDecimal("50.00"), erpDate));
        assertEquals(true, exactScore > withinToleranceScore);
    }

    @Test
    void scoresAmountOnlyWhenDateIsOutsideTolerance() {
        LocalDate erpDate = LocalDate.of(2026, 7, 15);
        assertEquals(60, matcher.score(bankTx(new BigDecimal("50.00"), erpDate.plusDays(2)), erpPayment(new BigDecimal("50.00"), erpDate)));
    }

    @Test
    void scoresZeroWhenAmountsDiffer() {
        LocalDate date = LocalDate.of(2026, 7, 15);
        assertEquals(0, matcher.score(bankTx(new BigDecimal("50.00"), date), erpPayment(new BigDecimal("51.00"), date)));
    }
}
