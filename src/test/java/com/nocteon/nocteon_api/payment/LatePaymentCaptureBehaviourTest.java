package com.nocteon.nocteon_api.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import com.nocteon.nocteon_api.audit.enums.AuditAction;
import com.nocteon.nocteon_api.audit.service.AuditLogService;
import com.nocteon.nocteon_api.notifications.event.LatePaymentCapturedEvent;
import com.nocteon.nocteon_api.order.dto.request.CreateRefundRequest;
import com.nocteon.nocteon_api.order.dto.response.OrderRefundResponse;
import com.nocteon.nocteon_api.order.entity.Order;
import com.nocteon.nocteon_api.order.entity.OrderRefund;
import com.nocteon.nocteon_api.order.enums.OrderStatus;
import com.nocteon.nocteon_api.order.repository.OrderRefundRepository;
import com.nocteon.nocteon_api.order.repository.OrderRepository;
import com.nocteon.nocteon_api.order.service.OrderRefundService;
import com.nocteon.nocteon_api.payment.dto.request.PaymobCallbackRequest;
import com.nocteon.nocteon_api.payment.dto.request.PaymobOrderObj;
import com.nocteon.nocteon_api.payment.dto.request.PaymobTransactionObj;
import com.nocteon.nocteon_api.payment.entity.Payment;
import com.nocteon.nocteon_api.payment.enums.PaymentStatus;
import com.nocteon.nocteon_api.payment.repository.PaymentRepository;
import com.nocteon.nocteon_api.payment.service.PaymentService;
import com.nocteon.nocteon_api.product.repository.ProductVariantRepository;
import com.nocteon.nocteon_api.product.service.InventoryMovementService;
import com.nocteon.nocteon_api.promoCode.service.PromoCodeService;

/**
 * The two halves the integration test cannot show at once, because the refund
 * endpoint would call the live gateway:
 *
 * <ul>
 *   <li>the late capture publishes the ops event and writes the alert row;</li>
 *   <li>the order state it leaves behind is accepted by the refund service and
 *       produces a refund row — with the gateway mocked, never called.</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class LatePaymentCaptureBehaviourTest {

    private static final String HMAC_SECRET = "late-capture-unit-secret";
    private static final long ORDER_ID = 74L;

    @Mock private PaymentRepository paymentRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private ProductVariantRepository variantRepository;
    @Mock private InventoryMovementService inventoryService;
    @Mock private AuditLogService auditLogService;
    @Mock private PromoCodeService promoCodeService;
    @Mock private OrderRefundRepository refundRepository;
    @Mock private PaymentService gatewayService;

    private PaymentService paymentService;
    private final List<Object> events = new ArrayList<>();

    @BeforeEach
    void setUp() {
        paymentService = new PaymentService(
                new RestTemplate(), paymentRepository, orderRepository, variantRepository,
                inventoryService, events::add, auditLogService, promoCodeService,
                mock(com.nocteon.nocteon_api.order.repository.OrderStatusHistoryRepository.class),
                mock(com.nocteon.nocteon_api.monitoring.metrics.PaymentMetrics.class),
                mock(com.nocteon.nocteon_api.monitoring.service.AlertService.class));
        ReflectionTestUtils.setField(paymentService, "hmacSecret", HMAC_SECRET);
    }

    @Test
    void lateCaptureAlertsOpsAndLeavesTheOrderRefundable() {
        Order order = Order.builder()
                .id(ORDER_ID)
                .orderNumber("ORD-LATE-74")
                .status(OrderStatus.CANCELLED)
                .paymentStatus(PaymentStatus.PENDING)
                .totalAmount(new BigDecimal("750.00"))
                .build();
        Payment payment = Payment.builder()
                .id(26L)
                .order(order)
                .amount(new BigDecimal("750.00"))
                .status(PaymentStatus.PENDING)
                .attemptNumber(1)
                .providerOrderId("74")
                .build();

        when(paymentRepository.findByProviderOrderIdForUpdate("74")).thenReturn(Optional.of(payment));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(orderRepository.findByIdForUpdate(ORDER_ID)).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        deliverSuccessWebhook();

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);

        assertThat(events)
                .as("the ops notification event is published, not just a log line")
                .anyMatch(event -> event instanceof LatePaymentCapturedEvent e
                        && e.orderId().equals(ORDER_ID)
                        && e.orderStatus().equals("CANCELLED"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(auditLogService).logFailure(
                eq(AuditAction.ORDER_PAYMENT_LATE_CAPTURE), isNull(), eq("system:payment-webhook"),
                eq("Order"), eq(ORDER_ID), eq("ORD-LATE-74"), isNull(), isNull(),
                anyMap(), anyMap(), metadata.capture(),
                eq("Money was captured on a terminal order; a refund is required."));
        assertThat(metadata.getValue())
                .containsEntry("lateCapture", true)
                .containsEntry("refundRequired", true)
                .containsEntry("orderStatus", "CANCELLED");

        // ── the refund path accepts exactly the state the webhook left ──
        OrderRefundService refundService = new OrderRefundService(
                orderRepository, refundRepository, paymentRepository, gatewayService, auditLogService,
                mock(com.nocteon.nocteon_api.monitoring.metrics.PaymentMetrics.class));

        when(paymentRepository.findFirstByOrderIdAndStatusOrderByPaidAtDesc(
                ORDER_ID, PaymentStatus.PAID))
                .thenReturn(Optional.of(payment));
        when(refundRepository.findByOrderIdOrderByCreatedAtAsc(ORDER_ID)).thenReturn(List.of());
        when(gatewayService.refund(payment, new BigDecimal("250.00"))).thenReturn("REF-LATE-1");
        when(refundRepository.save(any(OrderRefund.class))).thenAnswer(inv -> inv.getArgument(0));

        CreateRefundRequest request = new CreateRefundRequest();
        request.setAmount(new BigDecimal("250.00"));
        request.setReason("Late capture on a cancelled order");

        OrderRefundResponse response = refundService.refund(ORDER_ID, request, "ops@example.test");

        assertThat(response.getGatewayReference())
                .as("the refund was recorded through the gateway branch")
                .isEqualTo("REF-LATE-1");
        // 250 of 750 is a partial refund: the order stays PAID (only a full
        // return clears it to REFUNDED), keeping revenue and retryPayment honest.
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
    }

    private void deliverSuccessWebhook() {
        PaymobTransactionObj txn = new PaymobTransactionObj();
        txn.setId(990074L);
        txn.setSuccess(true);
        txn.setAmountCents(75000L);
        txn.setCurrency("EGP");
        txn.setCreatedAt("2026-12-07T20:35:58");
        txn.setErrorOccured(false);
        txn.setHasParentTransaction(false);
        txn.setIntegrationId(1L);
        txn.set3dSecure(false);
        txn.setAuth(true);
        txn.setCapture(true);
        txn.setRefunded(false);
        txn.setStandalonePayment(true);
        txn.setVoided(false);
        txn.setPending(false);
        txn.setOwner("1");

        PaymobOrderObj orderObj = new PaymobOrderObj();
        orderObj.setId(ORDER_ID);
        txn.setOrder(orderObj);

        PaymobCallbackRequest payload = new PaymobCallbackRequest();
        payload.setObj(txn);

        paymentService.handleCallback(hmacFor(txn), payload);
    }

    private static String hmacFor(PaymobTransactionObj txn) {
        String raw = "" + txn.getAmountCents()
                + txn.getCreatedAt()
                + txn.getCurrency()
                + txn.isErrorOccured()
                + txn.isHasParentTransaction()
                + txn.getId()
                + txn.getIntegrationId()
                + txn.is3dSecure()
                + txn.isAuth()
                + txn.isCapture()
                + txn.isRefunded()
                + txn.isStandalonePayment()
                + txn.isVoided()
                + txn.getOrder().getId()
                + txn.getOwner()
                + txn.isPending()
                + "" + "" + ""
                + txn.isSuccess();
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(HMAC_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            return HexFormat.of().formatHex(mac.doFinal(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("cannot compute test HMAC", e);
        }
    }
}
