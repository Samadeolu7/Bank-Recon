package com.java.bankrecon.domain;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class MatchResult {
    private int matchedCount;
    private int bankOnlyCount;
    private int erpOnlyCount;
}