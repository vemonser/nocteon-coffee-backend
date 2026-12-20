package com.nocteon.nocteon_api.payment.exception;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class PaymentWebhookEventNotFoundException extends BaseApiException {
    public PaymentWebhookEventNotFoundException() {
        super("error.webhookInbox.notFound", HttpStatus.NOT_FOUND, null, "WEBHOOK_EVENT_NOT_FOUND");
    }
}
