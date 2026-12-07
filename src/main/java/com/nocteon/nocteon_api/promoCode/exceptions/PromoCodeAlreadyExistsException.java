package com.nocteon.nocteon_api.promoCode.exceptions;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class PromoCodeAlreadyExistsException extends BaseApiException {
    public PromoCodeAlreadyExistsException() {
        super("error.promo.alreadyExists", HttpStatus.CONFLICT);
    }
}
