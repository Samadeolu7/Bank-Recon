package com.java.bankrecon.matching;

import com.java.bankrecon.domain.BankTransaction;
import com.java.bankrecon.domain.ErpPayment;
import org.springframework.stereotype.Component;

import java.util.Set;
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
    private static final int MIN_DIGITS_FOR_ID_TOKEN = 6;

    /**
     * Structural boilerplate that appears in the reference/narration of
     * nearly EVERY transaction on these bank feeds — channel prefixes,
     * the institution's own name, transfer-speak. Found live: "CPWInward"
     * (the inward-transfer channel prefix, present on both sides of two
     * completely unrelated customers' transactions) satisfied the plain
     * 5+-char token rule and awarded Tier.TOKEN's 60 points to a wrong
     * pair, which alone was enough to push an amount+date coincidence over
     * the HIGH auto-commit threshold. A token only means anything when
     * it's specific to the transaction: an id fragment (digit-dominant) or
     * a customer name — never one of these.
     */
    private static final Set<String> STRUCTURAL_TOKENS = Set.of(
            "CPWINWARD", "INWARD", "TRANSFER", "KRYSTAR", "TRUST",
            "INVESTMENT", "INVESTMEN", "LIMITED", "CUSTO", "CUSTOM",
            "CUSTOMER", "MONIEPOINT", "USSD", "MOBILE", "PAYMENT",
            "REPAYMENT", "KRYSTA");

    /**
     * A token is a genuine, transaction-specific identifier only if it is
     * digit-dominant (a real transaction id / reference number fragment)
     * or a name-like word that isn't structural boilerplate.
     */
    private static boolean isGenuineToken(String upperToken) {
        long digits = upperToken.chars().filter(Character::isDigit).count();
        if (digits >= MIN_DIGITS_FOR_ID_TOKEN) {
            return true;
        }
        return digits == 0 && !STRUCTURAL_TOKENS.contains(upperToken);
    }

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
        String haystack = concat(bank.getBankRef(), bank.getNarration()).toUpperCase();
        if (haystack.isBlank()) {
            return Tier.NONE;
        }

        String bankReference = erp.getBankReference();
        if (bankReference != null && !bankReference.isBlank()) {
            String cleanedReference = bankReference.trim();
            if (cleanedReference.length() >= MIN_WHOLE_MATCH_LENGTH
                    && haystack.contains(cleanedReference.toUpperCase())) {
                // The whole thing the officer typed appears verbatim in the bank record —
                // about as strong a signal as reconciliation gets short of an exact bank_ref match.
                return Tier.WHOLE;
            }

            // Officers sometimes paste extra text (a name, a note) alongside the
            // actual reference number — fall back to individual tokens, but
            // only transaction-specific ones (see isGenuineToken): structural
            // boilerplate shared by every narration on the feed must never
            // count as a reference hit between two unrelated transactions.
            Matcher matcher = TOKEN.matcher(cleanedReference);
            while (matcher.find()) {
                String upperToken = matcher.group().toUpperCase();
                if (isGenuineToken(upperToken) && haystack.contains(upperToken)) {
                    return Tier.TOKEN;
                }
            }
        }

        // No officer-entered reference at all: the ERP description itself is
        // often the bank narration pasted in by the officer (found live: a
        // till-to-bank transfer described "Transfer: FIP:MMB/AKINDELE
        // NAFISAT K/Transfer from AKINDELE" against the bank line
        // "FIP:MMB/AKINDELE NAFISAT K/Transfer from AKINDELE
        // Ref000117886412" — same customer, amount and day, but the
        // "Transfer: " label and the bank's trailing Ref id kept both
        // containment and Levenshtein below their floors, so it never
        // auto-matched). Treat the description as the reference when every
        // meaningful word of it appears in the bank line — the same rule
        // Django's match_is_reference_and_amount_verified() already accepts
        // for payments with no "| Ref:" segment, so what this commits is
        // exactly what Django's audit considers verified.
        if ((bankReference == null || bankReference.isBlank())
                && descriptionWordsAllIn(erp.getNarration(), haystack)) {
            return Tier.TOKEN;
        }

        // Reverse direction: the containment can also run the other way —
        // the BANK record's own reference token appearing inside the ERP
        // text (found live: an expense entry described "Bank Payment:
        // EXP-2026-000018 - FIP CHARGES Ref002278932824" against the bank
        // line "FIP CHARGES Ref002278932824" — no "| Ref:" segment, so the
        // forward check saw no reference at all and a same-amount pair with
        // a shared unique id went to review). Restricted to digit-dominant
        // id tokens only: names/boilerplate flowing this way would re-open
        // the structural-token hole the forward filter closed.
        String erpText = concat(erp.getBankReference(), erp.getNarration()).toUpperCase();
        if (!erpText.isBlank()) {
            Matcher bankTokens = TOKEN.matcher(haystack);
            while (bankTokens.find()) {
                String token = bankTokens.group();
                long digits = token.chars().filter(Character::isDigit).count();
                if (digits >= MIN_DIGITS_FOR_ID_TOKEN && erpText.contains(token)) {
                    return Tier.TOKEN;
                }
            }
        }
        return Tier.NONE;
    }

    private static final Pattern DESCRIPTION_WORD = Pattern.compile("[A-Z0-9]{4,}");
    private static final Set<String> DESCRIPTION_EXTRA_STOPWORDS = Set.of("FROM");

    /**
     * Mirrors Django's _reference_found_in() word-subset fallback
     * (banks/reconciliation_utils.py): every 4+-char alphanumeric word,
     * minus structural boilerplate (Django's list also drops "FROM"), must
     * be present in the bank haystack. A description with no meaningful
     * word at all never matches.
     */
    private static boolean descriptionWordsAllIn(String description, String upperHaystack) {
        if (description == null || description.isBlank()) {
            return false;
        }
        Matcher words = DESCRIPTION_WORD.matcher(description.toUpperCase());
        boolean any = false;
        while (words.find()) {
            String word = words.group();
            if (STRUCTURAL_TOKENS.contains(word) || DESCRIPTION_EXTRA_STOPWORDS.contains(word)) {
                continue;
            }
            if (!upperHaystack.contains(word)) {
                return false;
            }
            any = true;
        }
        return any;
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
