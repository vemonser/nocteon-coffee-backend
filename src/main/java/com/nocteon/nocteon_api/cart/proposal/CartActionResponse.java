package com.nocteon.nocteon_api.cart.proposal;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class CartActionResponse {

    private Long variantId;
    private int quantity;
    private String productSlug;
    private String productName;
    private String variantLabel;
    private java.math.BigDecimal unitPrice;
}
