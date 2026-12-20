package com.nocteon.nocteon_api.cart.proposal;

import java.math.BigDecimal;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class CartConfirmationResponse {

    private String proposalId;
    private String status;
    private CartConfirmationChannel channel;
    private CartActionResponse action;
    private Integer cartItemCount;
    private BigDecimal cartTotal;
}
