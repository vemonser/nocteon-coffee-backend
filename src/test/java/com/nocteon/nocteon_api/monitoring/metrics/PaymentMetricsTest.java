package com.nocteon.nocteon_api.monitoring.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.nocteon.nocteon_api.payment.enums.PaymentMethod;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class PaymentMetricsTest {

    @Test
    void recordsPaymentEventsWithStableNamesAndTags() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        PaymentMetrics metrics = new PaymentMetrics(registry);

        metrics.webhookOutcome(PaymentMetrics.WebhookOutcome.INVALID_HMAC);
        metrics.webhookOutcome(PaymentMetrics.WebhookOutcome.SUCCESS);
        metrics.checkout(PaymentMethod.ONLINE);
        metrics.retry(true);
        metrics.retry(false);
        metrics.paymentAttemptCreated();
        metrics.refund(true);
        metrics.unpaidOrdersExpired(3);
        metrics.gatewayError("refund");

        assertThat(registry.get(PaymentMetrics.WEBHOOKS).tag("outcome", "invalid_hmac").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get(PaymentMetrics.WEBHOOKS).tag("outcome", "success").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get(PaymentMetrics.CHECKOUTS).tag("method", "ONLINE").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get(PaymentMetrics.RETRIES).tag("result", "reused").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get(PaymentMetrics.RETRIES).tag("result", "new").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get(PaymentMetrics.ATTEMPTS).counter().count()).isEqualTo(1.0);
        assertThat(registry.get(PaymentMetrics.REFUNDS).tag("mode", "manual").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get(PaymentMetrics.UNPAID_EXPIRED).counter().count()).isEqualTo(3.0);
        assertThat(registry.get(PaymentMetrics.GATEWAY_ERRORS).tag("operation", "refund").counter().count())
                .isEqualTo(1.0);
    }
}
