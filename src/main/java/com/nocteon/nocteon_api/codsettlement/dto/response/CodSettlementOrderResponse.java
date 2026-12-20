package com.nocteon.nocteon_api.codsettlement.dto.response;

import java.math.BigDecimal;
import java.time.Instant;

public record CodSettlementOrderResponse(
        Long orderId,
        String orderNumber,
        BigDecimal expectedAmount,
        Instant deliveredAt) {
}
