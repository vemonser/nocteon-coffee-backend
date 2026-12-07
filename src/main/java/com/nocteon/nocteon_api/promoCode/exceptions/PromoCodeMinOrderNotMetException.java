package com.nocteon.nocteon_api.promoCode.exceptions;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class PromoCodeMinOrderNotMetException extends BaseApiException {
    public PromoCodeMinOrderNotMetException() {
        super("error.promo.minOrderNotMet", HttpStatus.BAD_REQUEST);
    }
}
