package com.java.bankrecon.matching;

import com.java.bankrecon.domain.BankTransaction;
import com.java.bankrecon.domain.ErpPayment;
import org.springframework.stereotype.Component;

/**
 * Scores the match between a bank transaction and an ERP payment
 * based on amount and date equality.
 *
 * Note: uses compareTo() not equals() for BigDecimal — equals() also compares scale
 * so 100.00.equals(100.0) is FALSE. compareTo() returns 0 for equal values regardless
 * of scale, which is what we want.
 */
@Component
public class ExactAmountDateMatcher {

    public int score(BankTransaction bankTx, ErpPayment erp) {
        boolean amountMatch = bankTx.getAmount().compareTo(erp.getAmount()) == 0;
        boolean dateMatch = !bankTx.getValueDate().isBefore(erp.getPaymentDate().minusDays(1))
                && !bankTx.getValueDate().isAfter(erp.getPaymentDate().plusDays(1));
        if (amountMatch && dateMatch) return 100;
        if (amountMatch) return 60;
        return 0;
    }
}
