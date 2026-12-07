package com.nocteon.nocteon_api.shippingZone.exception;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

/**
 * Checkout to a city no active zone covers (BR-006). This is the caller's
 * address, not a server fault: it answers 400 and says why.
 */
public class ShippingNotAvailableException extends BaseApiException {
    public ShippingNotAvailableException() {
        super("error.shipping.notAvailable", HttpStatus.BAD_REQUEST);
    }
}
