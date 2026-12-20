package com.nocteon.nocteon_api.cart.proposal;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class CartProposalResponse {

    private String proposalId;
    private String productSlug;
    private String productName;
    private Long variantId;
    private String variantLabel;
    private int quantity;
    private java.math.BigDecimal unitPrice;
    private java.math.BigDecimal totalPrice;
    private java.time.Instant expiresAt;
}
