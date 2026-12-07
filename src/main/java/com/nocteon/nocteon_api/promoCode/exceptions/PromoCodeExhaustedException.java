package com.nocteon.nocteon_api.promoCode.exceptions;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class PromoCodeExhaustedException extends BaseApiException {
    public PromoCodeExhaustedException() {
        super("error.promo.exhausted", HttpStatus.CONFLICT);
    }
}
