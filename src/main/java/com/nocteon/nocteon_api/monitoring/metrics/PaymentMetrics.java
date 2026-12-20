package com.nocteon.nocteon_api.monitoring.metrics;

import org.springframework.stereotype.Component;

import com.nocteon.nocteon_api.payment.enums.PaymentMethod;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * Payment-domain counters exposed on {@code /actuator/prometheus}.
 *
 * <p>These complement Spring's {@code http_server_requests_seconds_*} family:
 * that tells an operator an endpoint slowed down or failed; these tell them
 * WHICH payment event happened (a verified webhook, a duplicate, a forged
 * signature, a retry reusing a link, a refund, an expired unpaid checkout).
 */
@Component
public class PaymentMetrics {

    public static final String WEBHOOKS = "nocteon.payment.webhooks";
    public static final String CHECKOUTS = "nocteon.payment.checkouts";
    public static final String RETRIES = "nocteon.payment.retries";
    public static final String ATTEMPTS = "nocteon.payment.attempts";
    public static final String REFUNDS = "nocteon.payment.refunds";
    public static final String UNPAID_EXPIRED = "nocteon.payment.unpaid_expired";
    public static final String GATEWAY_ERRORS = "nocteon.payment.gateway_errors";

    private final MeterRegistry meterRegistry;

    public PaymentMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    public void webhookOutcome(WebhookOutcome outcome) {
        meterRegistry.counter(WEBHOOKS, "outcome", outcome.tag()).increment();
    }

    public void checkout(PaymentMethod method) {
        meterRegistry.counter(CHECKOUTS, "method", method == null ? "UNKNOWN" : method.name()).increment();
    }

    public void retry(boolean reusedLink) {
        meterRegistry.counter(RETRIES, "result", reusedLink ? "reused" : "new").increment();
    }

    public void paymentAttemptCreated() {
        meterRegistry.counter(ATTEMPTS).increment();
    }

    public void refund(boolean manual) {
        meterRegistry.counter(REFUNDS, "mode", manual ? "manual" : "gateway").increment();
    }

    public void unpaidOrdersExpired(int count) {
        if (count > 0) {
            meterRegistry.counter(UNPAID_EXPIRED).increment(count);
        }
    }

    public void gatewayError(String operation) {
        meterRegistry.counter(GATEWAY_ERRORS, "operation", operation).increment();
    }

    public enum WebhookOutcome {
        SUCCESS("success"),
        FAILURE("failed"),
        DUPLICATE("duplicate"),
        PENDING("pending"),
        INVALID_HMAC("invalid_hmac"),
        MISSING_PAYLOAD("missing_payload"),
        MISSING_ORDER("missing_order"),
        UNKNOWN_PAYMENT("unknown_payment"),
        AMOUNT_MISMATCH("amount_mismatch"),
        LATE_CAPTURE("late_capture");

        private final String tag;

        WebhookOutcome(String tag) {
            this.tag = tag;
        }

        public String tag() {
            return tag;
        }
    }
}
