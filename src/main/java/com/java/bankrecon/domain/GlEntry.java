package com.java.bankrecon.domain;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@NoArgsConstructor
public class GlEntry {
    Integer id;

    Integer bankAccountId;

    BigDecimal amount;

    Direction direction;

    LocalDate postingDate;

    String narration;

    String reference;
}
