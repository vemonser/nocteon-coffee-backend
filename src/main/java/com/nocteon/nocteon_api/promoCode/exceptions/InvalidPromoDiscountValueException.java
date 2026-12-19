package com.nocteon.nocteon_api.promoCode.exceptions;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

/**
 * A promo code was created/updated with a discount value outside its type's
 * bounds: PERCENTAGE must be 0–100, FIXED_AMOUNT must be greater than 0.
 */
public class InvalidPromoDiscountValueException extends BaseApiException {
    public InvalidPromoDiscountValueException() {
        super("error.promo.invalidDiscount", HttpStatus.BAD_REQUEST, null, "INVALID_PROMO_DISCOUNT");
    }
}
