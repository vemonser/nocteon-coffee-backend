package com.nocteon.nocteon_api.codsettlement.exception;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class CodSettlementNotFoundException extends BaseApiException {
    public CodSettlementNotFoundException() {
        super("error.codSettlement.notFound", HttpStatus.NOT_FOUND, null, "COD_SETTLEMENT_NOT_FOUND");
    }
}
