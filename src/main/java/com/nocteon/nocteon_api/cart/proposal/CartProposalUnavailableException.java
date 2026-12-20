package com.nocteon.nocteon_api.cart.proposal;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class CartProposalUnavailableException extends BaseApiException {

    public CartProposalUnavailableException() {
        super("error.cartProposal.unavailable", HttpStatus.SERVICE_UNAVAILABLE);
    }
}
