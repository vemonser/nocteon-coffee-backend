package com.nocteon.nocteon_api.payment.enums;

/**
 * Outcome of handling one Paymob transaction object, whether it arrived over
 * the signed webhook or through transaction-inquiry reconciliation.
 */
public enum PaymentWebhookResult {
    SUCCESS("success"),
    FAILED("failed"),
    DUPLICATE("duplicate"),
    PENDING("pending"),
    INVALID_HMAC("invalid_hmac"),
    MISSING_PAYLOAD("missing_payload"),
    MISSING_ORDER("missing_order"),
    UNKNOWN_PAYMENT("unknown_payment"),
    AMOUNT_MISMATCH("amount_mismatch"),
    LATE_CAPTURE("late_capture");

    private final String tag;

    PaymentWebhookResult(String tag) {
        this.tag = tag;
    }

    public String tag() {
        return tag;
    }
}
