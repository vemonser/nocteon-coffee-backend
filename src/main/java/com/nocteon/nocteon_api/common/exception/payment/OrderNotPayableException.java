package com.nocteon.nocteon_api.common.exception.payment;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

/** The order cannot take a (new) payment: wrong method, state, or already paid/refunded. */
public class OrderNotPayableException extends BaseApiException {
    public OrderNotPayableException(String reason) {
        super("error.order.notPayable", HttpStatus.CONFLICT, reason, "ORDER_NOT_PAYABLE");
    }
}
