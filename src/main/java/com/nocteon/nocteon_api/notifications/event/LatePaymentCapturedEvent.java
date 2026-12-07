package com.nocteon.nocteon_api.notifications.event;

import java.math.BigDecimal;

/**
 * BR-028: money was captured on an order that was already terminal.
 *
 * <p>Published in the webhook transaction and consumed after commit. It is the
 * realtime half of the ops alert; the audit row written next to it is the
 * durable half.
 */
public record LatePaymentCapturedEvent(Long orderId, BigDecimal amount, String orderStatus) {
}
