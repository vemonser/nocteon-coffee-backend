package com.nocteon.nocteon_api.cart.proposal;

/**
 * Raised when a product has multiple active variants and the caller did not provide an explicit,
 * matching visitor choice. The message is a model instruction listing the available variants.
 */
public class VariantChoiceRequiredException extends RuntimeException {

    public VariantChoiceRequiredException(String message) {
        super(message);
    }
}
