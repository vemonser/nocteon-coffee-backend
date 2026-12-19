package com.nocteon.nocteon_api.mail.event;

/** A declined payment attempt the buyer can retry; carries the attempt id for email idempotency. */
public record PaymentFailedEvent(Long orderId, Long paymentId) {}
