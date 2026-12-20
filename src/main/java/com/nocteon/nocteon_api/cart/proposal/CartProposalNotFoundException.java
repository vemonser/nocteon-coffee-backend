package com.nocteon.nocteon_api.cart.proposal;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

/**
 * Opaque refusal for missing, expired, consumed, mismatched or same-turn proposals.
 */
public class CartProposalNotFoundException extends BaseApiException {

    public CartProposalNotFoundException() {
        super("error.cartProposal.notFound", HttpStatus.NOT_FOUND);
    }
}
