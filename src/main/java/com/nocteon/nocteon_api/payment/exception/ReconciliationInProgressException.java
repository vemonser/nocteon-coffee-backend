package com.nocteon.nocteon_api.payment.exception;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class ReconciliationInProgressException extends BaseApiException {
    public ReconciliationInProgressException() {
        super("error.payment.reconciliationInProgress", HttpStatus.CONFLICT, null, "RECONCILIATION_RUNNING");
    }
}
