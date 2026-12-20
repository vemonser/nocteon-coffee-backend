package com.nocteon.nocteon_api.cart.proposal;

import java.math.BigDecimal;
import java.time.Instant;

public record PendingCartProposal(
        String proposalId,
        String sessionId,
        Long userId,
        String turnId,
        Long variantId,
        int quantity,
        String productSlug,
        String productName,
        String variantLabel,
        BigDecimal unitPrice,
        BigDecimal totalPrice,
        Instant expiresAt) {
}
