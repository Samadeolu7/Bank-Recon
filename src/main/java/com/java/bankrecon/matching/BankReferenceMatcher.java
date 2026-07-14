package com.java.bankrecon.matching;

import com.java.bankrecon.domain.BankTransaction;
import com.java.bankrecon.domain.ErpPayment;
import org.springframework.stereotype.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Scores an exact-token match between the cashier-entered bank reference
 * (ErpPayment.bankReference) and the real bank statement's reference and
 * narration text.
 *
 * Officers are required to type a bank reference at the point of payment —
 * a transaction number, a narration fragment, whatever they can pick off
 * the receipt or SMS alert — specifically so it can be cross-checked here.
 * A short free-text field scores badly under whole-string Levenshtein
 * similarity against a much longer bank narration (see FuzzyReferenceMatcher)
 * even when the officer typed the exact right fragment, because the overall
 * strings look nothing alike. This matcher instead looks for that fragment
 * appearing literally, case-insensitively, inside the bank's own reference
 * field or narration — which is a much stronger and more deliberate signal
 * than fuzzy similarity, since the officer was told to put it there for
 * exactly this purpose.
 */
@Component
public class BankReferenceMatcher {

    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9]{5,}");
    private static final int MIN_WHOLE_MATCH_LENGTH = 5;

    /**
     * How strongly the officer-entered bank reference matched the real bank
     * record. WHOLE is treated as authoritative elsewhere (MatchScorer,
     * TransactionMatcher) — it's the only truly idempotent identifier
     * available, since officers are instructed to always copy something
     * from the transaction into the ERP description specifically so it can
     * be traced back, whereas amount+date is just a coincidence heuristic.
     */
    public enum Tier {
        NONE(0), TOKEN(60), WHOLE(80);

        private final int points;

        Tier(int points) {
            this.points = points;
        }

        public int points() {
            return points;
        }
    }

    public Tier tier(ErpPayment erp, BankTransaction bank) {
        String bankReference = erp.getBankReference();
        if (bankReference == null || bankReference.isBlank()) {
            return Tier.NONE;
        }

        String haystack = concat(bank.getBankRef(), bank.getNarration()).toUpperCase();
        if (haystack.isBlank()) {
            return Tier.NONE;
        }

        String cleanedReference = bankReference.trim();
        if (cleanedReference.length() >= MIN_WHOLE_MATCH_LENGTH
                && haystack.contains(cleanedReference.toUpperCase())) {
            // The whole thing the officer typed appears verbatim in the bank record —
            // about as strong a signal as reconciliation gets short of an exact bank_ref match.
            return Tier.WHOLE;
        }

        // Officers sometimes paste extra text (a name, a note) alongside the
        // actual reference number — fall back to individual tokens.
        Matcher matcher = TOKEN.matcher(cleanedReference);
        while (matcher.find()) {
            if (haystack.contains(matcher.group().toUpperCase())) {
                return Tier.TOKEN;
            }
        }
        return Tier.NONE;
    }

    public int score(ErpPayment erp, BankTransaction bank) {
        return tier(erp, bank).points();
    }

    private String concat(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part != null) {
                sb.append(part).append(' ');
            }
        }
        return sb.toString();
    }
}
