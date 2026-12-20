package com.nocteon.nocteon_api.codsettlement.exception;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class CodSettlementNotResolvableException extends BaseApiException {
    public CodSettlementNotResolvableException() {
        super("error.codSettlement.notResolvable", HttpStatus.CONFLICT, null, "SETTLEMENT_NOT_RESOLVABLE");
    }
}
