package com.nocteon.nocteon_api.payment.dto.response;

import java.time.Instant;

import com.nocteon.nocteon_api.payment.enums.PaymentWebhookResult;
import com.nocteon.nocteon_api.payment.enums.WebhookInboxStatus;

public record PaymentWebhookEventDetailResponse(
        Long id,
        String providerTransactionId,
        String providerOrderId,
        String eventType,
        String receivedHmac,
        String rawPayload,
        WebhookInboxStatus status,
        PaymentWebhookResult result,
        String errorMessage,
        int replayCount,
        Instant receivedAt,
        Instant processedAt,
        Instant lastReplayedAt) {
}
