package com.java.bankrecon.domain;

import jakarta.persistence.*;
import lombok.Data;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "transactions", schema = "bank_feed")
@Data
@NoArgsConstructor
public class BankTransaction {

    @jakarta.persistence.Id
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;          // Primary key — UUID generated automatically

    @Column(name = "bank_ref", nullable = false)
    private String bankRef;   // Maps to the bank_ref column

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal amount;

    Integer bankAccountId;

    LocalDate valueDate;

    LocalDate postingDate;

    Direction direction;

    String reference;

    String narration;

    BigDecimal balanceAfter;

    Boolean matched;

    String matchConfidence;

    Integer matchedGlEntryId;

    Instant matchedAt;

    Instant createdAt;
}