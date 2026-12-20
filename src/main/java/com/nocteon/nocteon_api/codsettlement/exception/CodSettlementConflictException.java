package com.nocteon.nocteon_api.codsettlement.exception;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class CodSettlementConflictException extends BaseApiException {
    public CodSettlementConflictException() {
        super("error.codSettlement.concurrentUpdate", HttpStatus.CONFLICT, null, "SETTLEMENT_CONFLICT");
    }
}
