package com.nocteon.nocteon_api.monitoring.enums;

/**
 * The failure facts an operator must act on. Stable names are stored in
 * {@code system_alerts.type} and shipped in alert webhooks, so dashboards and
 * runbooks can key on them without parsing messages.
 */
public enum AlertType {
    /** An API request answered 5xx (unhandled error, gateway outage, refund refusal...). */
    HTTP_SERVER_ERROR,
    /** A payment webhook arrived without a valid HMAC (bad secret or forged call). */
    WEBHOOK_INVALID_HMAC,
    /** A signed webhook referenced an order id the system does not know. */
    WEBHOOK_UNKNOWN_PAYMENT,
    /** A signed webhook's amount did not match the payment row. */
    WEBHOOK_AMOUNT_MISMATCH,
    /** Money arrived on a terminal or already-paid order: a refund is required. */
    LATE_PAYMENT_CAPTURE,
    /** The Paymob transaction-inquiry reconciliation call failed for a payment. */
    PAYMENT_RECONCILIATION_ERROR
}
