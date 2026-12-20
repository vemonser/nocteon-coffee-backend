package com.nocteon.nocteon_api.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.address.entity.Address;
import com.nocteon.nocteon_api.address.repository.AddressRepository;
import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.enums.Provider;
import com.nocteon.nocteon_api.auth.repository.UserRepository;
import com.nocteon.nocteon_api.order.entity.Order;
import com.nocteon.nocteon_api.order.enums.OrderStatus;
import com.nocteon.nocteon_api.order.repository.OrderRepository;
import com.nocteon.nocteon_api.payment.entity.Payment;
import com.nocteon.nocteon_api.payment.enums.PaymentMethod;
import com.nocteon.nocteon_api.payment.enums.PaymentStatus;
import com.nocteon.nocteon_api.payment.repository.PaymentRepository;
import com.nocteon.nocteon_api.promoCode.entity.PromoCode;
import com.nocteon.nocteon_api.promoCode.entity.PromoCodeRedemption;
import com.nocteon.nocteon_api.promoCode.enums.PromoCodeDiscountType;
import com.nocteon.nocteon_api.promoCode.enums.PromoScopeType;
import com.nocteon.nocteon_api.promoCode.repository.PromoCodeRedemptionRepository;
import com.nocteon.nocteon_api.promoCode.repository.PromoCodeRepository;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * BLA-019 / QA-025, end to end: a success webhook that arrives after the order
 * is already terminal must record the captured money, keep the order terminal,
 * leave a durable ops signal, and leave a refund path open.
 *
 * <p>The webhook is signed with a real HMAC and delivered over the real HTTP
 * route, so the verification path is production's. The gateway itself is never
 * called: the success/failure callback is an inbound request, not an outbound
 * call to Paymob.
 *
 * <p>The class is deliberately NOT {@code @Transactional}: the webhook commits
 * its own transaction and the audit/notification rows must be visible after it.
 * Every fixture is removed in {@link #cleanUp()}.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class LatePaymentCaptureIntegrationTest {

    private static final String HMAC_SECRET = "late-capture-integration-secret";
    private static final BigDecimal ORDER_TOTAL = new BigDecimal("750.00");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private AddressRepository addressRepository;
    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private PaymentRepository paymentRepository;
    @Autowired
    private PromoCodeRepository promoCodeRepository;
    @Autowired
    private PromoCodeRedemptionRepository redemptionRepository;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
        registry.add("application.paymob.hmac-secret", () -> HMAC_SECRET);
    }

    private String suffix;
    private User admin;
    private User customer;
    private Address address;
    private final List<Long> orderIds = new ArrayList<>();
    private final List<Long> promoIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8);

        admin = userRepository.save(User.builder()
                .username("late-admin-" + suffix)
                .email("late-admin-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("ADMIN")
                .enabled(true)
                .build());

        customer = userRepository.save(User.builder()
                .username("late-customer-" + suffix)
                .email("late-customer-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("CUSTOMER")
                .enabled(true)
                .build());

        address = addressRepository.save(Address.builder()
                .user(customer)
                .fullName("Late Customer")
                .phone("+201000000000")
                .street("12 Nile Street")
                .city("Cairo")
                .country("Egypt")
                .postalCode("11511")
                .isDefault(true)
                .build());
    }

    @AfterEach
    void cleanUp() {
        for (Long orderId : orderIds) {
            jdbcTemplate.update("delete from promo_code_redemptions where order_id = ?", orderId);
            jdbcTemplate.update(
                    "delete from notifications where entity_type = 'order' and entity_id = ?", orderId);
            jdbcTemplate.update(
                    "delete from audit_logs where entity_type = 'Order' and entity_id = ?", orderId);
            jdbcTemplate.update("delete from system_alerts where type = 'LATE_PAYMENT_CAPTURE' "
                    + "and context like ?", "%\"orderId\":" + orderId + ",%");
            jdbcTemplate.update("delete from order_status_history where order_id = ?", orderId);
            jdbcTemplate.update("delete from payments where order_id = ?", orderId);
            jdbcTemplate.update("delete from orders where id = ?", orderId);
        }
        for (Long promoId : promoIds) {
            jdbcTemplate.update("delete from promo_codes where id = ?", promoId);
        }
        if (customer != null) {
            jdbcTemplate.update("delete from addresses where user_id = ?", customer.getId());
        }
        if (admin != null && customer != null) {
            jdbcTemplate.update("delete from users where id in (?, ?)", admin.getId(), customer.getId());
        }
    }

    // ─── late success on a CANCELLED order ────────────────────────────────

    @Test
    void successfulWebhookOnPendingOrderRecordsConfirmedHistory() throws Exception {
        Order order = saveOrder(OrderStatus.PENDING, PaymentStatus.PENDING, null);
        savePayment(order);

        deliverSuccessWebhook(order.getId());

        Order saved = orderRepository.findById(order.getId()).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(saved.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        java.util.Map<String, Object> history = jdbcTemplate.queryForMap(
                "select from_status, to_status, changed_by from order_status_history where order_id = ?",
                order.getId());
        assertThat(history.get("from_status")).isEqualTo("PENDING");
        assertThat(history.get("to_status")).isEqualTo("CONFIRMED");
        assertThat(history.get("changed_by")).isEqualTo("system:payment-webhook");
    }

    @Test
    void lateSuccessOnCancelledOrderRecordsMoneyRaisesAlertAndKeepsTheOrderTerminal() throws Exception {
        Order order = saveOrder(OrderStatus.CANCELLED, PaymentStatus.PENDING, null);
        Payment payment = savePayment(order);

        deliverSuccessWebhook(order.getId());

        Payment savedPayment = paymentRepository.findById(payment.getId()).orElseThrow();
        Order savedOrder = orderRepository.findById(order.getId()).orElseThrow();

        assertThat(savedPayment.getStatus())
                .as("the money is the truth: the payment is PAID")
                .isEqualTo(PaymentStatus.PAID);
        assertThat(savedPayment.getPaidAt()).isNotNull();
        assertThat(savedPayment.getProviderPaymentId()).isEqualTo("990074");
        assertThat(savedOrder.getStatus())
                .as("a cancelled order stays cancelled; it is never shipped")
                .isEqualTo(OrderStatus.CANCELLED);
        assertThat(savedOrder.getPaymentStatus())
                .as("the order records the captured payment so a refund is possible")
                .isEqualTo(PaymentStatus.PAID);

        Integer auditRows = jdbcTemplate.queryForObject(
                "select count(*) from audit_logs where entity_type = 'Order' and entity_id = ? "
                        + "and action = 'ORDER_PAYMENT_LATE_CAPTURE' and success = false",
                Integer.class, order.getId());
        assertThat(auditRows)
                .as("an operator can query the late capture; a log line alone is not enough")
                .isEqualTo(1);

        Integer alertRows = jdbcTemplate.queryForObject(
                "select count(*) from system_alerts where type = 'LATE_PAYMENT_CAPTURE' "
                        + "and context like ?",
                Integer.class, "%\"orderId\":" + order.getId() + ",%");
        assertThat(alertRows)
                .as("the same fact reaches the operational alert stream and dashboard")
                .isEqualTo(1);

        String metadata = jdbcTemplate.queryForObject(
                "select metadata from audit_logs where entity_type = 'Order' and entity_id = ? "
                        + "and action = 'ORDER_PAYMENT_LATE_CAPTURE'",
                String.class, order.getId());
        assertThat(metadata)
                .as("the alert says what the operator must do")
                .contains("refundRequired")
                .contains("lateCapture");

        Integer notifications = waitForOpsNotification(order.getId());
        assertThat(notifications)
                .as("eligible operators also get a notification, not only an audit row")
                .isGreaterThanOrEqualTo(1);
    }

    // ─── a failed payment stays retryable; expiry releases the redemption ──

    @Test
    void failedPaymentKeepsTheOrderRetryableAndPromoHeld() throws Exception {
        PromoCode promo = savePromo("LATE-PROMO-" + suffix);
        Order order = saveOrder(OrderStatus.PENDING, PaymentStatus.PENDING, promo);
        redemptionRepository.save(PromoCodeRedemption.builder()
                .promoCode(promo)
                .user(customer)
                .order(order)
                .discountAmount(new BigDecimal("10.00"))
                .build());
        Payment payment = savePayment(order);

        deliverFailureWebhook(order.getId());

        Order savedOrder = orderRepository.findById(order.getId()).orElseThrow();
        assertThat(savedOrder.getStatus())
                .as("a declined attempt leaves the order payable again")
                .isEqualTo(OrderStatus.PENDING);
        assertThat(savedOrder.getPaymentStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(paymentRepository.findById(payment.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.FAILED);

        Integer activeRedemptions = jdbcTemplate.queryForObject(
                "select count(*) from promo_code_redemptions where order_id = ? and released_at is null",
                Integer.class, order.getId());
        assertThat(activeRedemptions)
                .as("the promo stays held while retry is possible")
                .isEqualTo(1);

        Instant releasedAt = jdbcTemplate.queryForObject(
                "select released_at from promo_code_redemptions where order_id = ?",
                Instant.class, order.getId());
        assertThat(releasedAt).isNull();
    }

    // ─── a success after the expiry sweep marked the payment FAILED ───────

    /**
     * The expiry sweep stores FAILED before Paymob may still capture. A later
     * success must record the money and the late-capture alert, exactly as it
     * does for a PENDING payment.
     */
    @Test
    void lateSuccessAfterAnExpiryFailureIsStillRecorded() throws Exception {
        Order order = saveOrder(OrderStatus.CANCELLED, PaymentStatus.FAILED, null);
        Payment payment = savePayment(order, 1, order.getId(), PaymentStatus.FAILED);

        deliverSuccessWebhook(order.getId());

        Payment savedPayment = paymentRepository.findById(payment.getId()).orElseThrow();
        Order savedOrder = orderRepository.findById(order.getId()).orElseThrow();

        assertThat(savedPayment.getStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(savedOrder.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(savedOrder.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);

        Integer auditRows = jdbcTemplate.queryForObject(
                "select count(*) from audit_logs where entity_type = 'Order' and entity_id = ? "
                        + "and action = 'ORDER_PAYMENT_LATE_CAPTURE'",
                Integer.class, order.getId());
        assertThat(auditRows).isEqualTo(1);
    }

    // ─── a later failed attempt must not cancel a paid order ──────────────

    @Test
    void aLaterFailedAttemptDoesNotCancelAPaidOrder() throws Exception {
        Order order = saveOrder(OrderStatus.PENDING, PaymentStatus.PENDING, null);
        Payment first = savePayment(order);
        deliverSuccessWebhook(order.getId());

        Payment second = savePayment(order, 2, order.getId() + 1_000_000L, PaymentStatus.PENDING);
        deliverFailureWebhook(order.getId() + 1_000_000L);

        Order savedOrder = orderRepository.findById(order.getId()).orElseThrow();
        assertThat(savedOrder.getStatus())
                .as("a second attempt's failure cannot cancel a paid order")
                .isEqualTo(OrderStatus.CONFIRMED);
        assertThat(savedOrder.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(paymentRepository.findById(first.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.PAID);
        assertThat(paymentRepository.findById(second.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.FAILED);
    }

    // ─── fixtures ─────────────────────────────────────────────────────────

    private Order saveOrder(OrderStatus status, PaymentStatus paymentStatus, PromoCode promo) {
        Order order = Order.builder()
                .orderNumber("LATE-" + suffix + "-" + (orderIds.size() + 1))
                .user(customer)
                .address(address)
                .status(status)
                .paymentStatus(paymentStatus)
                .paymentMethod(PaymentMethod.ONLINE)
                .totalAmount(ORDER_TOTAL)
                .shippingCost(new BigDecimal("30.00"))
                .promoCode(promo)
                .discountAmount(promo == null ? BigDecimal.ZERO : new BigDecimal("10.00"))
                .build();
        order = orderRepository.save(order);
        orderIds.add(order.getId());
        return order;
    }

    private Payment savePayment(Order order) {
        return savePayment(order, 1, order.getId(), PaymentStatus.PENDING);
    }

    private Payment savePayment(Order order, int attempt, long providerOrderId, PaymentStatus status) {
        return paymentRepository.save(Payment.builder()
                .order(order)
                .amount(ORDER_TOTAL)
                .currency("EGP")
                .status(status)
                .attemptNumber(attempt)
                .providerOrderId(String.valueOf(providerOrderId))
                .build());
    }

    private PromoCode savePromo(String code) {
        PromoCode promo = promoCodeRepository.save(PromoCode.builder()
                .code(code)
                .discountType(PromoCodeDiscountType.PERCENTAGE)
                .discountValue(BigDecimal.TEN)
                .scopeType(PromoScopeType.GLOBAL)
                .maxTotalRedemptions(1)
                .maxRedemptionsPerUser(1)
                .validFrom(Instant.now().minusSeconds(3600))
                .validUntil(Instant.now().plusSeconds(3600))
                .active(true)
                .build());
        promoIds.add(promo.getId());
        return promo;
    }

    private Integer waitForOpsNotification(Long orderId) throws InterruptedException {
        for (int attempt = 0; attempt < 50; attempt++) {
            Integer count = jdbcTemplate.queryForObject(
                    "select count(*) from notifications where recipient_user_id = ? "
                            + "and type = 'payment.late_capture' and entity_type = 'order' and entity_id = ?",
                    Integer.class, admin.getId(), orderId);
            if (count != null && count > 0) {
                return count;
            }
            Thread.sleep(100L);
        }
        return 0;
    }

    // ─── webhook delivery ─────────────────────────────────────────────────

    private void deliverSuccessWebhook(long orderId) throws Exception {
        deliver(webhookBody(orderId, true), hmacFor(orderId, true));
    }

    private void deliverFailureWebhook(long orderId) throws Exception {
        deliver(webhookBody(orderId, false), hmacFor(orderId, false));
    }

    private void deliver(String body, String hmac) throws Exception {
        mockMvc.perform(post("/api/orders/payment/webhook")
                        .param("hmac", hmac)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
    }

    private static String webhookBody(long orderId, boolean success) {
        return """
                {
                  "type": "TRANSACTION",
                  "obj": {
                    "id": 990074,
                    "success": %s,
                    "amount_cents": 75000,
                    "currency": "EGP",
                    "is_refunded": false,
                    "is_voided": false,
                    "is_3d_secure": false,
                    "is_auth": true,
                    "is_capture": true,
                    "is_standalone_payment": true,
                    "pending": false,
                    "has_parent_transaction": false,
                    "integration_id": 1,
                    "owner": "1",
                    "created_at": "2026-12-07T20:35:58",
                    "error_occured": %s,
                    "order": { "id": %d },
                    "source_data": { "pan": "", "sub_type": "", "type": "" }
                  }
                }
                """.formatted(success, !success, orderId);
    }

    /** Mirrors PaymentService.verifyHmac: same field order, same algorithm. */
    private static String hmacFor(long orderId, boolean success) {
        String raw = "75000"
                + "2026-12-07T20:35:58"
                + "EGP"
                + (!success)
                + false
                + 990074L
                + 1L
                + false
                + true
                + true
                + false
                + true
                + false
                + orderId
                + "1"
                + false
                + ""
                + ""
                + ""
                + success;
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(HMAC_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            return HexFormat.of().formatHex(mac.doFinal(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("cannot compute test HMAC", e);
        }
    }
}
