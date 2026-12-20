package com.nocteon.nocteon_api.codsettlement.dto.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.nocteon.nocteon_api.codsettlement.enums.CodSettlementStatus;

public record CodSettlementResponse(
        Long id,
        String courier,
        String reference,
        Instant periodStart,
        Instant periodEnd,
        BigDecimal expectedAmount,
        BigDecimal collectedAmount,
        BigDecimal courierFee,
        BigDecimal differenceAmount,
        CodSettlementStatus status,
        String notes,
        String resolutionNote,
        String resolvedBy,
        Instant resolvedAt,
        String createdBy,
        Instant createdAt,
        long orderCount,
        List<CodSettlementOrderResponse> orders) {
}
