package com.nocteon.nocteon_api.promoCode.exceptions;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class PromoCodeNotApplicableException extends BaseApiException {
    public PromoCodeNotApplicableException() {
        super("error.promo.notApplicable", HttpStatus.BAD_REQUEST);
    }
}
