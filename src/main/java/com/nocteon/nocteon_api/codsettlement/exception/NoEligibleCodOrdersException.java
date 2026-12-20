package com.nocteon.nocteon_api.codsettlement.exception;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class NoEligibleCodOrdersException extends BaseApiException {
    public NoEligibleCodOrdersException() {
        super("error.codSettlement.noEligibleOrders", HttpStatus.CONFLICT, null, "NO_ELIGIBLE_COD_ORDERS");
    }
}
