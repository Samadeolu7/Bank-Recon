package com.java.bankrecon.repository;

import com.java.bankrecon.domain.ErpPayment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;


@Repository
public class ErpPaymentReader {

    private final JdbcTemplate jdbcTemplate;

    public ErpPaymentReader(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Fetches all loan payments recorded in the ERP for a specific bank account
     * on a specific date. These are what credit officers claimed was paid.
     *
     * Joins transactions_transaction → transactions_transactionentry → accounts_account
     * to find credits to the bank account's GL account on the given date.
     */
    public List<ErpPayment> fetchForDate(Integer bankAccountId, LocalDate date) {
        String sql = """
                SELECT
                    t.id                         AS payment_id,
                    te.amount,
                    t.description                AS narration,
                    t.date                       AS payment_date,
                    t.created_by_id              AS officer_user_id,
                    u.first_name || ' ' || u.last_name AS officer_name,
                    la.loan_number
                FROM transactions_transaction t
                JOIN transactions_transactionentry te ON te.transaction_id = t.id
                JOIN accounts_account a ON te.account_id = a.id
                JOIN users_user u ON t.created_by_id = u.id
                LEFT JOIN loans_loanaccount la
                    ON t.workflow_reference LIKE 'LN-PMT-' || la.loan_number || '%'
                WHERE a.id = (
                    SELECT gl_account_id FROM banks_bankaccount WHERE id = ?
                )
                AND te.side = 'DR'        -- Payment credits cash account = debit in double-entry
                AND t.date = ?
                AND t.is_posted = TRUE
                ORDER BY t.date, t.id
                """;

        return jdbcTemplate.query(sql, (rs, rowNum) -> {
            ErpPayment p = new ErpPayment();
            p.setPaymentId(rs.getInt("payment_id"));
            p.setAmount(rs.getBigDecimal("amount"));
            p.setNarration(rs.getString("narration"));
            p.setPaymentDate(rs.getDate("payment_date").toLocalDate());
            p.setOfficerName(rs.getString("officer_name"));
            p.setLoanNumber(rs.getString("loan_number"));
            return p;
        }, bankAccountId, date);
    }
}