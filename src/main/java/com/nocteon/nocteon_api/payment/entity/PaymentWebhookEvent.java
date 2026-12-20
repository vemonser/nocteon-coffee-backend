package com.nocteon.nocteon_api.payment.entity;

import java.time.Instant;

import com.nocteon.nocteon_api.common.entity.BaseEntity;
import com.nocteon.nocteon_api.payment.enums.PaymentWebhookResult;
import com.nocteon.nocteon_api.payment.enums.WebhookInboxStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

/**
 * The raw Paymob webhook as it arrived, before any processing. The payload and
 * received HMAC are kept so an operator can inspect a failed/ignored delivery
 * and replay it through the exact same verification/idempotency path.
 */
@Entity
@SuperBuilder
@Table(name = "payment_webhook_events", indexes = {
        @Index(name = "idx_payment_webhook_events_received", columnList = "received_at"),
        @Index(name = "idx_payment_webhook_events_status", columnList = "status")
})
@NoArgsConstructor
@AllArgsConstructor
@Getter
@Setter
public class PaymentWebhookEvent extends BaseEntity {

    @Column(name = "provider_transaction_id", length = 255)
    private String providerTransactionId;

    @Column(name = "provider_order_id", length = 255)
    private String providerOrderId;

    @Column(name = "event_type", length = 100)
    private String eventType;

    @Column(name = "received_hmac", length = 512)
    private String receivedHmac;

    @Column(name = "raw_payload", nullable = false, columnDefinition = "TEXT")
    private String rawPayload;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private WebhookInboxStatus status;

    @Enumerated(EnumType.STRING)
    @Column(length = 64)
    private PaymentWebhookResult result;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @Column(name = "replay_count", nullable = false)
    private int replayCount;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Column(name = "processed_at")
    private Instant processedAt;

    @Column(name = "last_replayed_at")
    private Instant lastReplayedAt;
}
