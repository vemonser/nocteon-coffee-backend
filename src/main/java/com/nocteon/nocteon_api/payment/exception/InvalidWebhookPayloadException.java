package com.nocteon.nocteon_api.payment.exception;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class InvalidWebhookPayloadException extends BaseApiException {
    public InvalidWebhookPayloadException() {
        super("error.payment.webhookInvalidPayload", HttpStatus.BAD_REQUEST, null, "WEBHOOK_INVALID_PAYLOAD");
    }
}
