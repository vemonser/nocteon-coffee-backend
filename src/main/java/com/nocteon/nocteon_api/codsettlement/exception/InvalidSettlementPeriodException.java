package com.nocteon.nocteon_api.codsettlement.exception;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class InvalidSettlementPeriodException extends BaseApiException {
    public InvalidSettlementPeriodException() {
        super("error.codSettlement.invalidPeriod", HttpStatus.BAD_REQUEST, null, "INVALID_SETTLEMENT_PERIOD");
    }
}
