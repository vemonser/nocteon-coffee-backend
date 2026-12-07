package com.nocteon.nocteon_api.promoCode.exceptions;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class PromoCodeCategoryRequiredException extends BaseApiException {
    public PromoCodeCategoryRequiredException() {
        super("error.promo.categoryRequired", HttpStatus.BAD_REQUEST);
    }
}
