package com.nocteon.nocteon_api.promoCode.exceptions;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class PromoCodeAlreadyUsedException extends BaseApiException {
    public PromoCodeAlreadyUsedException() {
        super("error.promo.alreadyUsed", HttpStatus.CONFLICT);
    }
}
