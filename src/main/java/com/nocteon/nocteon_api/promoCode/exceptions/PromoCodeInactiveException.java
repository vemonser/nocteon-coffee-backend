package com.nocteon.nocteon_api.promoCode.exceptions;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class PromoCodeInactiveException extends BaseApiException {
    public PromoCodeInactiveException() {
        super("error.promo.inactive", HttpStatus.BAD_REQUEST);
    }
}
