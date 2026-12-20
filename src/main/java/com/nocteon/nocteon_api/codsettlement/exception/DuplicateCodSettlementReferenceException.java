package com.nocteon.nocteon_api.codsettlement.exception;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class DuplicateCodSettlementReferenceException extends BaseApiException {
    public DuplicateCodSettlementReferenceException() {
        super("error.codSettlement.duplicateReference", HttpStatus.CONFLICT, null, "DUPLICATE_SETTLEMENT_REFERENCE");
    }
}
