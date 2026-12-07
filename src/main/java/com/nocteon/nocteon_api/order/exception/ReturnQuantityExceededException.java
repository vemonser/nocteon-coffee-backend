package com.nocteon.nocteon_api.order.exception;

import org.springframework.http.HttpStatus;

/**
 * A return larger than what is STILL returnable, because earlier returns took
 * the units.
 *
 * <p>A 409, not a 400: the body is well formed and the quantity may be within
 * the ordered amount — the line's state (units already recorded as returned) is
 * what refuses it. That is the same answer a concurrent second return gets once
 * the order-row lock serializes it behind the first, so a client can treat both
 * as "someone else already returned these".
 */
public class ReturnQuantityExceededException extends InvalidReturnException {

    public ReturnQuantityExceededException(String available) {
        super("error.return.quantityTooLarge", HttpStatus.CONFLICT, available);
    }
}
