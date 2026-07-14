package com.java.bankrecon.matching;

import com.java.bankrecon.domain.BankTransaction;
import com.java.bankrecon.domain.ErpPayment;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Scores the match between a bank transaction and an ERP payment
 * based on amount and date equality.
 *
 * Note: uses compareTo() not equals() for BigDecimal — equals() also compares scale
 * so 100.00.equals(100.0) is FALSE. compareTo() returns 0 for equal values regardless
 * of scale, which is what we want.
 *
 * dateToleranceDays is deliberately kept tight (default 1) even though
 * Django's candidate pool now spans a much wider window (days on either
 * side of the reconciliation date, to catch late-posted transactions) —
 * a same-amount pair whose dates are further apart than this should only
 * ever earn the 60-point "amount-only" score, not the full 100. Widening
 * the candidate pool and widening this tolerance are separate concerns:
 * the former decides what's even considered, the latter decides how
 * strong a coincidence "same day-ish" is once two amounts already match.
 */
@Component
public class ExactAmountDateMatcher {

    @Value("${matching.date-tolerance-days:1}")
    private int dateToleranceDays;

    public int score(BankTransaction bankTx, ErpPayment erp) {
        boolean amountMatch = bankTx.getAmount().compareTo(erp.getAmount()) == 0;
        boolean dateMatch = !bankTx.getValueDate().isBefore(erp.getPaymentDate().minusDays(dateToleranceDays))
                && !bankTx.getValueDate().isAfter(erp.getPaymentDate().plusDays(dateToleranceDays));
        if (amountMatch && dateMatch) return 100;
        if (amountMatch) return 60;
        return 0;
    }
}
