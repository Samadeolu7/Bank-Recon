package com.java.bankrecon.repository;

import com.java.bankrecon.domain.BankTransaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface BankTransactionRepository extends JpaRepository<BankTransaction, UUID> {
    // JpaRepository<EntityType, PrimaryKeyType>

    // FREE methods Spring Data generates for you:
    // save(entity)          → INSERT or UPDATE
    // findById(id)          → SELECT WHERE id = ?  → returns Optional<BankTransaction>
    // findAll()             → SELECT all rows
    // delete(entity)        → DELETE
    // existsById(id)        → SELECT COUNT > 0

    // CUSTOM method — Spring reads the name and generates the SQL:
    boolean existsByBankAccountIdAndBankRef(Integer bankAccountId, String bankRef);
    // Generates: SELECT COUNT(*) > 0 WHERE bank_account_id = ? AND bank_ref = ?
}