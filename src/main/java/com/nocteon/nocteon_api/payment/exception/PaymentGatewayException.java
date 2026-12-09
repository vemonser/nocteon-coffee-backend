package com.nocteon.nocteon_api.payment.exception;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

/**
 * The payment gateway could not be reached or answered something unusable.
 *
 * <p>This is not the caller's fault and not a validation failure: the provider
 * is down or misconfigured. 502 lets the client retry and keeps the failure
 * distinguishable from a 500 inside our own code.
 */
public class PaymentGatewayException extends BaseApiException {

    public PaymentGatewayException(String detail) {
        super("error.payment.gateway", HttpStatus.BAD_GATEWAY, detail);
    }

    public PaymentGatewayException(String detail, Throwable cause) {
        super("error.payment.gateway", HttpStatus.BAD_GATEWAY, detail);
        initCause(cause);
    }
}
