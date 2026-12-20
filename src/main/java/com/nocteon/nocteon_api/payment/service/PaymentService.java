package com.nocteon.nocteon_api.payment.service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import com.nocteon.nocteon_api.audit.enums.AuditAction;
import com.nocteon.nocteon_api.audit.service.AuditLogService;
import com.nocteon.nocteon_api.common.exception.notFound.OrderNotFoundException;
import com.nocteon.nocteon_api.monitoring.enums.AlertSeverity;
import com.nocteon.nocteon_api.monitoring.enums.AlertType;
import com.nocteon.nocteon_api.monitoring.metrics.PaymentMetrics;
import com.nocteon.nocteon_api.monitoring.service.AlertService;
import com.nocteon.nocteon_api.notifications.event.LatePaymentCapturedEvent;
import com.nocteon.nocteon_api.notifications.event.PaymentFailedEvent;
import com.nocteon.nocteon_api.notifications.event.PaymentSucceededEvent;
import com.nocteon.nocteon_api.order.entity.Order;
import com.nocteon.nocteon_api.order.entity.OrderStatusHistory;
import com.nocteon.nocteon_api.order.enums.OrderStatus;
import com.nocteon.nocteon_api.order.repository.OrderRepository;
import com.nocteon.nocteon_api.order.repository.OrderStatusHistoryRepository;
import com.nocteon.nocteon_api.payment.dto.request.PaymobCallbackRequest;
import com.nocteon.nocteon_api.payment.dto.request.PaymobTransactionObj;
import com.nocteon.nocteon_api.payment.entity.Payment;
import com.nocteon.nocteon_api.payment.exception.PaymentGatewayException;
import com.nocteon.nocteon_api.payment.exception.RefundFailedException;
import com.nocteon.nocteon_api.payment.enums.PaymentStatus;
import com.nocteon.nocteon_api.payment.enums.PaymentWebhookResult;
import com.nocteon.nocteon_api.payment.repository.PaymentRepository;
import com.nocteon.nocteon_api.product.entity.ProductVariant;
import com.nocteon.nocteon_api.product.repository.ProductVariantRepository;
import com.nocteon.nocteon_api.product.service.InventoryMovementService;
import com.nocteon.nocteon_api.promoCode.service.PromoCodeService;

import org.springframework.transaction.annotation.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentService {

    @Value("${application.paymob.api-key}")
    private String apiKey;

    @Value("${application.paymob.integration-id}")
    private String integrationId;

    @Value("${application.paymob.iframe-id}")
    private String iframeId;

    @Value("${application.paymob.hmac-secret}")
    private String hmacSecret;

    private final RestTemplate restTemplate;
    private final PaymentRepository paymentRepository;
    private final OrderRepository orderRepository;
    private final ProductVariantRepository variantRepository;
    private final InventoryMovementService inventoryService;
    private final ApplicationEventPublisher eventPublisher;
    private final AuditLogService auditLogService;
    private final PromoCodeService promoCodeService;
    private final OrderStatusHistoryRepository historyRepository;
    private final PaymentMetrics paymentMetrics;
    private final AlertService alertService;

    @Transactional
    public String initiatePayment(Order order, String firstName,
            String lastName, String email, String phone) {
        int attemptNumber = paymentRepository.countByOrderId(order.getId()) + 1;

        Payment payment = Payment.builder()
                .order(order)
                .attemptNumber(attemptNumber)
                .amount(order.getTotalAmount())
                .currency("EGP")
                .status(PaymentStatus.PENDING)
                .build();
        payment = paymentRepository.save(payment);

        // 2. Auth Token
        String authToken = getAuthToken();

        // 3. Create Order في Paymob - باستخدام payment.getId()
        String providerOrderId = createPaymobOrder(authToken, order, payment.getId(), attemptNumber);

        // 4. Payment Key
        String paymentKey = getPaymentKey(
                authToken, providerOrderId, order.getTotalAmount(),
                firstName, lastName, email, phone);

        // 5. حدّث الـ Payment بالـ providerOrderId والرابط (عشان الـ retry/الـ refresh يقدر يرجّعه)
        String paymentUrl = "https://accept.paymob.com/api/acceptance/iframes/"
                + iframeId + "?payment_token=" + paymentKey;
        payment.setProviderOrderId(providerOrderId);
        payment.setPaymentUrl(paymentUrl);
        paymentRepository.save(payment);
        paymentMetrics.paymentAttemptCreated();

        return paymentUrl;
    }

    @Transactional
    public PaymentWebhookResult handleCallback(String hmac, PaymobCallbackRequest payload) {
        PaymobTransactionObj txn = payload.getObj();

        if (txn == null) {
            log.warn("Webhook payload missing 'obj'");
            paymentMetrics.webhookOutcome(PaymentWebhookResult.MISSING_PAYLOAD);
            return PaymentWebhookResult.MISSING_PAYLOAD;
        }

        String txnId = txn.getId() == null ? "unknown" : txn.getId().toString();

        if (!verifyHmac(txn, hmac)) {
            log.warn("Invalid HMAC for payment callback, transaction id: {}", txn.getId());
            paymentMetrics.webhookOutcome(PaymentWebhookResult.INVALID_HMAC);
            Map<String, Object> context = new LinkedHashMap<>();
            context.put("transactionId", txnId);
            context.put("hmacProvided", hmac != null && !hmac.isBlank());
            alertService.raise(
                    AlertType.WEBHOOK_INVALID_HMAC,
                    AlertSeverity.WARNING,
                    "Payment webhook failed HMAC verification",
                    "payment-webhook",
                    context);
            return PaymentWebhookResult.INVALID_HMAC;
        }

        return processTransaction(txn, "system:payment-webhook", "Payment succeeded via Paymob webhook");
    }

    /**
     * Apply a transaction fetched from Paymob inquiry (reconciliation). The
     * inquiry is authenticated against Paymob directly, so no webhook HMAC is
     * involved; all idempotency and alert logic is shared with the webhook path.
     */
    @Transactional
    public PaymentWebhookResult reconcileTransaction(PaymobTransactionObj txn) {
        return processTransaction(txn, "system:payment-reconciliation",
                "Payment reconciled via Paymob transaction inquiry");
    }

    private PaymentWebhookResult processTransaction(PaymobTransactionObj txn,
            String historyActor, String historyNote) {
        if (txn == null) {
            log.warn("Payment transaction missing");
            paymentMetrics.webhookOutcome(PaymentWebhookResult.MISSING_PAYLOAD);
            return PaymentWebhookResult.MISSING_PAYLOAD;
        }

        String txnId = txn.getId() == null ? "unknown" : txn.getId().toString();
        String providerOrderId = txn.getOrder() != null
                ? txn.getOrder().getId().toString()
                : null;

        if (providerOrderId == null) {
            log.warn("Payment transaction missing order id");
            paymentMetrics.webhookOutcome(PaymentWebhookResult.MISSING_ORDER);
            return PaymentWebhookResult.MISSING_ORDER;
        }

        Payment payment = paymentRepository
                .findByProviderOrderIdForUpdate(providerOrderId)
                .orElse(null);

        if (payment == null) {
            log.warn("Payment not found for provider order: {}", providerOrderId);
            paymentMetrics.webhookOutcome(PaymentWebhookResult.UNKNOWN_PAYMENT);
            Map<String, Object> context = new LinkedHashMap<>();
            context.put("providerOrderId", providerOrderId);
            context.put("transactionId", txnId);
            alertService.raise(
                    AlertType.WEBHOOK_UNKNOWN_PAYMENT,
                    AlertSeverity.WARNING,
                    "Signed payment webhook referenced an unknown provider order",
                    providerOrderId,
                    context);
            return PaymentWebhookResult.UNKNOWN_PAYMENT;
        }

        // A signed webhook for a different amount is not this payment. The
        // signature proves Paymob sent it; the amount proves which attempt it
        // belongs to.
        if (txn.getAmountCents() != null && payment.getAmount() != null
                && txn.getAmountCents()
                        != payment.getAmount().multiply(BigDecimal.valueOf(100)).longValue()) {
            log.warn("Webhook amount {} does not match payment {} amount {}; ignoring",
                    txn.getAmountCents(), payment.getId(), payment.getAmount());
            paymentMetrics.webhookOutcome(PaymentWebhookResult.AMOUNT_MISMATCH);
            Map<String, Object> context = new LinkedHashMap<>();
            context.put("paymentId", payment.getId());
            context.put("providerOrderId", providerOrderId);
            context.put("transactionId", txnId);
            context.put("expectedAmountCents",
                    payment.getAmount().multiply(BigDecimal.valueOf(100)).longValue());
            context.put("receivedAmountCents", txn.getAmountCents());
            alertService.raise(
                    AlertType.WEBHOOK_AMOUNT_MISMATCH,
                    AlertSeverity.CRITICAL,
                    "Payment webhook amount did not match the payment row",
                    providerOrderId,
                    context);
            return PaymentWebhookResult.AMOUNT_MISMATCH;
        }

        if (payment.getStatus() == PaymentStatus.PAID) {
            log.info("Payment {} already processed with status {}, ignoring duplicate webhook",
                    payment.getId(), payment.getStatus());
            paymentMetrics.webhookOutcome(PaymentWebhookResult.DUPLICATE);
            return PaymentWebhookResult.DUPLICATE;
        }
        if (payment.getStatus() == PaymentStatus.FAILED && !txn.isSuccess()) {
            log.info("Payment {} already failed, ignoring duplicate failure webhook", payment.getId());
            paymentMetrics.webhookOutcome(PaymentWebhookResult.DUPLICATE);
            return PaymentWebhookResult.DUPLICATE;
        }
        // A pending callback is not a failure: the buyer may still pay, and
        // cancelling here released stock for a sale that can still happen.
        if (!txn.isSuccess() && txn.isPending()) {
            log.info("Payment {} is still pending at the gateway; no state change", payment.getId());
            paymentMetrics.webhookOutcome(PaymentWebhookResult.PENDING);
            return PaymentWebhookResult.PENDING;
        }

        // The order row is the serialization point. Two attempts on one order
        // lock different payment rows; without this lock a later failure could
        // cancel an order an earlier attempt already paid.
        Order order = orderRepository.findByIdForUpdate(payment.getOrder().getId())
                .orElseThrow(OrderNotFoundException::new);
        boolean orderTerminal = order.getStatus() == OrderStatus.CANCELLED
                || order.getStatus() == OrderStatus.DELIVERED;
        PaymentStatus orderPaymentStatusBefore = order.getPaymentStatus();
        PaymentWebhookResult outcome;

        if (txn.isSuccess()) {
            payment.setStatus(PaymentStatus.PAID);
            payment.setProviderPaymentId(txn.getId().toString());
            payment.setPaymentMethod(
                    txn.getSourceData() != null ? txn.getSourceData().getSubType() : null);
            payment.setPaidAt(Instant.now());
            if (orderTerminal) {
                // BR-028: money captured on a dead order. Record the money truth,
                // keep the order untouched, and raise a DURABLE ops signal — an
                // audit row plus an operator notification. Resurrecting the order
                // would ship something already written off, on stock that the
                // cancellation already gave back to the shelf. The order's
                // payment_status is PAID so the existing refund endpoint accepts
                // it; the alert says a refund is required.
                order.setPaymentStatus(PaymentStatus.PAID);
                auditLateCapture(order, payment, orderPaymentStatusBefore, historyActor);
                eventPublisher.publishEvent(new LatePaymentCapturedEvent(
                        order.getId(), payment.getAmount(), order.getStatus().name()));
                alertLateCapture(order, payment);
                log.warn("Late success webhook for terminal order {} (status {}). "
                        + "Payment recorded as PAID, order left untouched — ops alerted, refund required.",
                        order.getId(), order.getStatus());
                outcome = PaymentWebhookResult.LATE_CAPTURE;
            } else if (orderPaymentStatusBefore == PaymentStatus.PAID) {
                // Another attempt already captured this order. Record the second
                // capture and alert; do not move the status or consume stock.
                auditLateCapture(order, payment, orderPaymentStatusBefore, historyActor);
                eventPublisher.publishEvent(new LatePaymentCapturedEvent(
                        order.getId(), payment.getAmount(), order.getStatus().name()));
                alertLateCapture(order, payment);
                log.warn("Second capture for order {} on payment {}; refund required",
                        order.getId(), payment.getId());
                outcome = PaymentWebhookResult.LATE_CAPTURE;
            } else {
                // Never regress a manually advanced order. The state machine
                // owns CONFIRMED -> PROCESSING -> SHIPPED; the payment only
                // completes a PENDING checkout.
                if (order.getStatus() == OrderStatus.PENDING) {
                    order.setStatus(OrderStatus.CONFIRMED);
                    historyRepository.save(new OrderStatusHistory(order, OrderStatus.PENDING,
                            OrderStatus.CONFIRMED, historyNote, historyActor, false));
                }
                order.setPaymentStatus(PaymentStatus.PAID);
                // The units are consumed through InventoryMovementService, so
                // the payment writes its stock movement in the same transaction
                // as the payment row. A second success must not consume twice:
                // the ledger says whether this order already took its units.
                if (inventoryService.consumedByOrder(order.getId()).isEmpty()) {
                    order.getItems().forEach(item -> {
                        ProductVariant variant = item.getProductVariant();
                        InventoryMovementService.StockChange change = inventoryService.consumeForOrder(
                                variant.getId(), item.getQuantity(), historyActor, order.getId());
                        if (change != null && change.crossedReorderThreshold(variant.getReorderThreshold())) {
                            eventPublisher.publishEvent(new com.nocteon.nocteon_api.notifications.event.StockChangedEvent(
                                    variant.getId(), variant.getProduct().getSlug(), variant.getSku(),
                                    change.before(), change.after(), variant.getReorderThreshold()));
                        }
                    });
                }
                eventPublisher.publishEvent(new PaymentSucceededEvent(order.getId(), payment.getAmount()));
                eventPublisher.publishEvent(new com.nocteon.nocteon_api.mail.event.PaymentSucceededEvent(
                        order.getId(), payment.getId()));
                outcome = PaymentWebhookResult.SUCCESS;
            }

        } else {
            payment.setStatus(PaymentStatus.FAILED);
            payment.setFailureReason(
                    txn.getData() != null ? txn.getData().getMessage() : "Payment failed");
            if (!orderTerminal
                    && orderPaymentStatusBefore != PaymentStatus.PAID
                    && order.getStatus() == OrderStatus.PENDING) {
                // A declined attempt is retryable: keep the order PENDING,
                // its stock reservation and promo redemption alive so the
                // buyer can retry (payment_status FAILED shows the decline).
                // The unpaid sweep still cancels the order after the timeout,
                // releasing stock, promo and writing the cancellation history.
                order.setPaymentStatus(PaymentStatus.FAILED);
                eventPublisher.publishEvent(new com.nocteon.nocteon_api.mail.event.PaymentFailedEvent(
                        order.getId(), payment.getId()));
            } else {
                log.warn("Failure webhook for order {} (status {}, payment {}) — order left untouched",
                        order.getId(), order.getStatus(), orderPaymentStatusBefore);
            }
            outcome = PaymentWebhookResult.FAILED;
        }

        if (payment.getStatus() == PaymentStatus.FAILED
                && order.getPaymentStatus() != PaymentStatus.PAID) {
            eventPublisher.publishEvent(new PaymentFailedEvent(order.getId(), payment.getAmount()));
        }

        paymentRepository.save(payment);
        orderRepository.save(order);
        paymentMetrics.webhookOutcome(outcome);

        log.info("Payment {} for order {} - status: {}",
                txn.getId(), order.getId(), payment.getStatus());
        return outcome;
    }

    /** A durable alert for a late/second capture; the audit row stays the legal record. */
    private void alertLateCapture(Order order, Payment payment) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("orderId", order.getId());
        context.put("orderNumber", order.getOrderNumber());
        context.put("orderStatus", order.getStatus().name());
        context.put("paymentId", payment.getId());
        context.put("amount", payment.getAmount());
        context.put("providerPaymentId", payment.getProviderPaymentId());
        alertService.raise(
                AlertType.LATE_PAYMENT_CAPTURE,
                AlertSeverity.CRITICAL,
                "Payment captured on an order that cannot be fulfilled normally; refund required",
                "order:" + order.getId() + ":payment:" + payment.getId(),
                context);
    }

    /**
     * The durable alert for BR-028: money captured on a terminal order.
     *
     * <p>A warning log lives only in the container's console, so the capture
     * would be discovered by someone happening to read it. This row is queryable
     * from the audit page and carries the refund obligation; the notification
     * listener fans the same fact out to the operators' bell.
     */
    private void auditLateCapture(Order order, Payment payment, PaymentStatus paymentStatusBefore, String actor) {
        Map<String, Object> oldValues = new LinkedHashMap<>();
        oldValues.put("status", order.getStatus().name());
        oldValues.put("paymentStatus", paymentStatusBefore == null ? null : paymentStatusBefore.name());

        Map<String, Object> newValues = new LinkedHashMap<>();
        newValues.put("paymentStatus", PaymentStatus.PAID.name());
        newValues.put("amount", payment.getAmount());
        newValues.put("providerPaymentId", payment.getProviderPaymentId());
        newValues.put("paidAt", payment.getPaidAt() == null ? null : payment.getPaidAt().toString());

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("lateCapture", true);
        metadata.put("refundRequired", true);
        metadata.put("orderStatus", order.getStatus().name());
        metadata.put("paymentId", payment.getId());

        auditLogService.logFailure(AuditAction.ORDER_PAYMENT_LATE_CAPTURE,
                null, actor, "Order", order.getId(), order.getOrderNumber(),
                null, null, oldValues, newValues, metadata,
                "Money was captured on a terminal order; a refund is required.");
    }

    private boolean verifyHmac(PaymobTransactionObj txn, String receivedHmac) {
        try {
            if (hmacSecret == null || hmacSecret.isBlank()) {
                log.error("PAYMOB_HMAC_SECRET is not configured; refusing every payment webhook");
                return false;
            }
            StringBuilder sb = new StringBuilder();
            sb.append(txn.getAmountCents());
            sb.append(txn.getCreatedAt());
            sb.append(txn.getCurrency());
            sb.append(txn.isErrorOccured());
            sb.append(txn.isHasParentTransaction());
            sb.append(txn.getId());
            sb.append(txn.getIntegrationId());
            sb.append(txn.is3dSecure());
            sb.append(txn.isAuth());
            sb.append(txn.isCapture());
            sb.append(txn.isRefunded());
            sb.append(txn.isStandalonePayment());
            sb.append(txn.isVoided());
            sb.append(txn.getOrder() != null ? txn.getOrder().getId() : "");
            sb.append(txn.getOwner());
            sb.append(txn.isPending());
            sb.append(txn.getSourceData() != null ? txn.getSourceData().getPan() : "");
            sb.append(txn.getSourceData() != null ? txn.getSourceData().getSubType() : "");
            sb.append(txn.getSourceData() != null ? txn.getSourceData().getType() : "");
            sb.append(txn.isSuccess());

            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(hmacSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            byte[] hash = mac.doFinal(sb.toString().getBytes(StandardCharsets.UTF_8));

            String computed = HexFormat.of().formatHex(hash);

            return MessageDigest.isEqual(
                    computed.getBytes(StandardCharsets.UTF_8),
                    receivedHmac.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            log.error("HMAC verification failed", e);
            return false;
        }
    }

    /**
     * Refund a payment through the gateway.
     *
     * <p>The money leaves the store HERE or nowhere: the refund is recorded
     * only when the gateway has accepted it, so a refund row always means
     * the customer has the money back.
     *
     * <p>Paymob's Accept API takes the PARENT transaction id and the amount in
     * CENTS, and answers with the refund's own transaction id — which is
     * stored as the refund's gateway reference.
     *
     * @param payment the payment to refund
     * @param amount  how much to give back
     * @return the gateway's own reference for the refund
     */
    public String refund(Payment payment, BigDecimal amount) {
        if (payment.getProviderPaymentId() == null || payment.getProviderPaymentId().isBlank()) {
                throw new RefundFailedException(
                                "The payment has no gateway transaction, so it cannot be refunded through the gateway.");
        }

        int amountCents = amount.multiply(BigDecimal.valueOf(100)).intValueExact();

        Map<String, Object> body = new HashMap<>();
        body.put("parent_transaction_id", payment.getProviderPaymentId());
        body.put("amount_cents", String.valueOf(amountCents));

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(getAuthToken());

        Map<String, Object> response;
        try {
                response = restTemplate.exchange(
                                "https://accept.paymob.com/api/acceptance/refunds",
                                HttpMethod.POST,
                                new HttpEntity<>(body, headers),
                                new ParameterizedTypeReference<Map<String, Object>>() {
                                }).getBody();
        } catch (RestClientException ex) {
                log.warn("Paymob refused the refund of payment {}: {}", payment.getId(), ex.getMessage());
                paymentMetrics.gatewayError("refund");
                throw new RefundFailedException(
                                "The payment gateway refused the refund: " + ex.getMessage(), ex);
        }

        if (response == null || response.get("id") == null) {
                paymentMetrics.gatewayError("refund");
                throw new RefundFailedException("The payment gateway did not accept the refund.");
        }

        String reference = response.get("id").toString();
        log.info("Paymob refund {} for payment {} ({} cents)", reference, payment.getId(), amountCents);
        return reference;
    }

    /**
     * Ask Paymob for the latest transaction of a provider order id.
     *
     * <p>Used by reconciliation when a webhook may have been lost. 404 means the
     * buyer never reached a transaction, so it is an empty answer, not an
     * outage; other transport failures are gateway errors and are surfaced as
     * {@link PaymentGatewayException} (HTTP 502).
     */
    public Optional<PaymobTransactionObj> inquireTransaction(String providerOrderId) {
        if (providerOrderId == null || providerOrderId.isBlank()) {
            return Optional.empty();
        }
        String authToken = getAuthToken();

        Map<String, Object> body = new HashMap<>();
        body.put("order_id", providerOrderId);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(authToken);

        try {
            ResponseEntity<PaymobTransactionObj> response = restTemplate.exchange(
                    "https://accept.paymob.com/api/ecommerce/orders/transaction_inquiry",
                    HttpMethod.POST,
                    new HttpEntity<>(body, headers),
                    PaymobTransactionObj.class);
            return Optional.ofNullable(response.getBody());
        } catch (HttpClientErrorException.NotFound ex) {
            return Optional.empty();
        } catch (RestClientException ex) {
            paymentMetrics.gatewayError("inquiry");
            throw new PaymentGatewayException("The payment gateway could not be reached.", ex);
        }
    }

    @SuppressWarnings("unchecked")
    private String getAuthToken() {
        Map<String, Object> body = new HashMap<>();
        body.put("api_key", apiKey);

        Map<String, Object> response = postForMap(
                "https://accept.paymob.com/api/auth/tokens", body);

        if (response == null || response.get("token") == null) {
            paymentMetrics.gatewayError("paymob");
            throw new PaymentGatewayException("Paymob did not return an auth token.");
        }
        return (String) response.get("token");
    }

    @SuppressWarnings("unchecked")
    private String createPaymobOrder(String authToken, Order order, Long paymentId, int attemptNumber) {
        Map<String, Object> body = new HashMap<>();
        body.put("auth_token", authToken);
        body.put("delivery_needed", false);
        body.put("amount_cents",
                order.getTotalAmount()
                        .multiply(BigDecimal.valueOf(100)).intValue());
        body.put("currency", "EGP");
        body.put("merchant_order_id", "order-" + order.getId() + "-attempt-" + attemptNumber);
        body.put("items", List.of());

        Map<String, Object> response = postForMap(
                "https://accept.paymob.com/api/ecommerce/orders", body);

        if (response == null || response.get("id") == null) {
            paymentMetrics.gatewayError("paymob");
            throw new PaymentGatewayException("Paymob did not return an order id.");
        }
        return response.get("id").toString();
    }

    @SuppressWarnings("unchecked")
    private String getPaymentKey(String authToken, String providerOrderId,
            BigDecimal amount, String firstName, String lastName,
            String email, String phone) {

        Map<String, Object> billingData = new HashMap<>();
        billingData.put("first_name", firstName);
        billingData.put("last_name", lastName);
        billingData.put("email", email);
        billingData.put("phone_number", phone);
        billingData.put("apartment", "NA");
        billingData.put("floor", "NA");
        billingData.put("street", "NA");
        billingData.put("building", "NA");
        billingData.put("shipping_method", "NA");
        billingData.put("postal_code", "NA");
        billingData.put("city", "NA");
        billingData.put("country", "EG");
        billingData.put("state", "NA");

        Map<String, Object> body = new HashMap<>();
        body.put("auth_token", authToken);
        body.put("amount_cents",
                amount.multiply(BigDecimal.valueOf(100)).intValue());
        body.put("expiration", 3600);
        body.put("order_id", providerOrderId);
        body.put("billing_data", billingData);
        body.put("currency", "EGP");
        body.put("integration_id", Integer.parseInt(integrationId));

        Map<String, Object> response = postForMap(
                "https://accept.paymob.com/api/acceptance/payment_keys", body);

        if (response == null || response.get("token") == null) {
            paymentMetrics.gatewayError("paymob");
            throw new PaymentGatewayException("Paymob did not return a payment key.");
        }
        return (String) response.get("token");
    }

    /**
     * One Paymob POST, with the transport failure translated.
     *
     * <p>{@code RestTemplate} throws {@code RestClientException} for a refused
     * connection or a timeout. Letting it reach the catch-all produced a 500
     * with "An unexpected error occurred" — the buyer retried nothing and the
     * log blamed the app. 502 says "the provider is unavailable; try again".
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> postForMap(String url, Map<String, Object> body) {
        try {
            return (Map<String, Object>) restTemplate.postForObject(url, body, Map.class);
        } catch (RestClientException ex) {
            paymentMetrics.gatewayError("paymob");
            throw new PaymentGatewayException("The payment gateway could not be reached.", ex);
        }
    }
}