package com.nocteon.nocteon_api.promoCode.exceptions;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class PromoCodeNotFoundException extends BaseApiException {
    public PromoCodeNotFoundException() {
        super("error.promo.notFound", HttpStatus.BAD_REQUEST);
    }
}
