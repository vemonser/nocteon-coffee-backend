package com.nocteon.nocteon_api.promoCode.exceptions;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class PromoCodeExpiredException extends BaseApiException {
    public PromoCodeExpiredException() {
        super("error.promo.expired", HttpStatus.BAD_REQUEST);
    }
}
