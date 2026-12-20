package com.nocteon.nocteon_api.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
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
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.address.entity.Address;
import com.nocteon.nocteon_api.address.repository.AddressRepository;
import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.enums.Provider;
import com.nocteon.nocteon_api.auth.repository.UserRepository;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.order.entity.Order;
import com.nocteon.nocteon_api.order.enums.OrderStatus;
import com.nocteon.nocteon_api.order.repository.OrderRepository;
import com.nocteon.nocteon_api.payment.entity.Payment;
import com.nocteon.nocteon_api.payment.enums.PaymentMethod;
import com.nocteon.nocteon_api.payment.enums.PaymentStatus;
import com.nocteon.nocteon_api.payment.repository.PaymentRepository;
import com.nocteon.nocteon_api.support.TestJwtKeys;

@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class PaymentWebhookInboxIntegrationTest {

    private static final String HMAC_SECRET = "inbox-integration-secret";
    private static final long TXN_ID = 990123L;
    private static final String TXN_CREATED_AT = "2026-12-07T20:35:58";

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserRepository userRepository;
    @Autowired private AddressRepository addressRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private PaymentRepository paymentRepository;

    private String suffix;
    private User admin;
    private User customer;
    private Address address;
    private Order order;
    private Payment payment;
    private long baselineEventId;
    private String providerOrderId;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
        registry.add("application.paymob.hmac-secret", () -> HMAC_SECRET);
    }

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        admin = userRepository.save(User.builder()
                .username("inbox-admin-" + suffix)
                .email("inbox-admin-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("ADMIN")
                .enabled(true)
                .isActive(true)
                .build());
        customer = userRepository.save(User.builder()
                .username("inbox-customer-" + suffix)
                .email("inbox-customer-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("CUSTOMER")
                .enabled(true)
                .isActive(true)
                .build());
        address = addressRepository.save(Address.builder()
                .user(customer)
                .fullName("Inbox Buyer")
                .phone("+201000000000")
                .street("12 Nile Street")
                .city("Cairo")
                .country("Egypt")
                .postalCode("11511")
                .isDefault(true)
                .build());
        order = orderRepository.save(Order.builder()
                .orderNumber("INBOX-" + suffix)
                .user(customer)
                .address(address)
                .status(OrderStatus.PENDING)
                .paymentStatus(PaymentStatus.PENDING)
                .paymentMethod(PaymentMethod.ONLINE)
                .totalAmount(new BigDecimal("150.00"))
                .shippingCost(new BigDecimal("30.00"))
                .build());
        providerOrderId = String.valueOf(910_000_000L + order.getId());
        payment = paymentRepository.save(Payment.builder()
                .order(order)
                .attemptNumber(1)
                .amount(new BigDecimal("150.00"))
                .currency("EGP")
                .status(PaymentStatus.PENDING)
                .providerOrderId(providerOrderId)
                .build());
        baselineEventId = jdbcTemplate.queryForObject(
                "select coalesce(max(id), 0) from payment_webhook_events", Long.class);
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("delete from payment_webhook_events where id > ?", baselineEventId);
        jdbcTemplate.update("delete from system_alerts where type = 'WEBHOOK_INVALID_HMAC' "
                + "and context like ?", "%" + TXN_ID + "%");
        jdbcTemplate.update("delete from email_log where related_entity_type = 'ORDER' and related_entity_id = ?",
                order.getId());
        jdbcTemplate.update("delete from notifications where entity_type = 'order' and entity_id = ?",
                order.getId());
        jdbcTemplate.update("delete from audit_logs where entity_type = 'Order' and entity_id = ?",
                order.getId());
        jdbcTemplate.update("delete from order_status_history where order_id = ?", order.getId());
        jdbcTemplate.update("delete from payments where order_id = ?", order.getId());
        jdbcTemplate.update("delete from orders where id = ?", order.getId());
        jdbcTemplate.update("delete from addresses where user_id = ?", customer.getId());
        jdbcTemplate.update("delete from users where id in (?, ?)", admin.getId(), customer.getId());
    }

    @Test
    void webhookIsStoredRawProcessedAndReplayGoesThroughIdempotency() throws Exception {
        long amountCents = 15_000L;
        String body = webhookBody(amountCents, true);

        mockMvc.perform(post("/api/orders/payment/webhook")
                        .param("hmac", hmacFor(amountCents, true))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        Long eventId = jdbcTemplate.queryForObject(
                "select id from payment_webhook_events where provider_order_id = ? order by id desc limit 1",
                Long.class, providerOrderId);
        assertThat(jdbcTemplate.queryForObject(
                "select status from payment_webhook_events where id = ?", String.class, eventId))
                .isEqualTo("PROCESSED");
        assertThat(jdbcTemplate.queryForObject(
                "select result from payment_webhook_events where id = ?", String.class, eventId))
                .isEqualTo("SUCCESS");
        assertThat(jdbcTemplate.queryForObject(
                "select raw_payload from payment_webhook_events where id = ?", String.class, eventId))
                .contains("\"id\": " + TXN_ID);
        assertThat(orderRepository.findById(order.getId()).orElseThrow().getStatus())
                .isEqualTo(OrderStatus.CONFIRMED);
        assertThat(paymentRepository.findById(payment.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.PAID);

        mockMvc.perform(get("/api/dashboard/payment-webhooks/{id}", eventId)
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSED"))
                .andExpect(jsonPath("$.data.result").value("SUCCESS"))
                .andExpect(jsonPath("$.data.replayCount").value(0))
                .andExpect(jsonPath("$.data.rawPayload").value(org.hamcrest.Matchers.containsString(String.valueOf(TXN_ID))));

        mockMvc.perform(get("/api/dashboard/payment-webhooks")
                        .param("status", "PROCESSED")
                        .param("page", "0")
                        .param("size", "10")
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].providerOrderId").value(providerOrderId));

        mockMvc.perform(post("/api/dashboard/payment-webhooks/{id}/replay", eventId)
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("IGNORED"))
                .andExpect(jsonPath("$.data.result").value("DUPLICATE"))
                .andExpect(jsonPath("$.data.replayCount").value(1))
                .andExpect(jsonPath("$.data.lastReplayedAt").isNotEmpty());

        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from order_status_history where order_id = ? and to_status = 'CONFIRMED'",
                Integer.class, order.getId()))
                .isEqualTo(1);
        assertThat(paymentRepository.findById(payment.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.PAID);

        mockMvc.perform(get("/api/dashboard/payment-webhooks/{id}", eventId)
                        .with(user(UserPrincipal.create(customer))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/dashboard/payment-webhooks/{id}", eventId)
                        .with(user("moderator").authorities(
                                new SimpleGrantedAuthority("dashboard:read"),
                                new SimpleGrantedAuthority("order:read"),
                                new SimpleGrantedAuthority("audit:read"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/dashboard/payment-webhooks/{id}", eventId))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void invalidHmacIsStoredAsInvalidSignatureAndReplayDoesNotProcess() throws Exception {
        mockMvc.perform(post("/api/orders/payment/webhook")
                        .param("hmac", "not-valid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody(15_000L, true)))
                .andExpect(status().isOk());

        Long eventId = jdbcTemplate.queryForObject(
                "select id from payment_webhook_events where provider_order_id = ? order by id desc limit 1",
                Long.class, providerOrderId);
        assertThat(jdbcTemplate.queryForObject(
                "select status from payment_webhook_events where id = ?", String.class, eventId))
                .isEqualTo("INVALID_SIGNATURE");
        assertThat(jdbcTemplate.queryForObject(
                "select result from payment_webhook_events where id = ?", String.class, eventId))
                .isEqualTo("INVALID_HMAC");
        assertThat(orderRepository.findById(order.getId()).orElseThrow().getStatus())
                .isEqualTo(OrderStatus.PENDING);

        mockMvc.perform(post("/api/dashboard/payment-webhooks/{id}/replay", eventId)
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INVALID_SIGNATURE"))
                .andExpect(jsonPath("$.data.result").value("INVALID_HMAC"))
                .andExpect(jsonPath("$.data.replayCount").value(1));
        assertThat(paymentRepository.findById(payment.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.PENDING);
    }

    @Test
    void invalidJsonIsSavedAsFailedAndRejectedWithStableCode() throws Exception {
        mockMvc.perform(post("/api/orders/payment/webhook")
                        .param("hmac", "sig")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{broken"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("WEBHOOK_INVALID_PAYLOAD"));

        assertThat(jdbcTemplate.queryForObject(
                "select status from payment_webhook_events where id > ? order by id desc limit 1",
                String.class, baselineEventId))
                .isEqualTo("FAILED");
        assertThat(jdbcTemplate.queryForObject(
                "select raw_payload from payment_webhook_events where id > ? order by id desc limit 1",
                String.class, baselineEventId))
                .isEqualTo("{broken");
    }

    @Test
    void replayingAnUnknownEventIsStructured404() throws Exception {
        mockMvc.perform(post("/api/dashboard/payment-webhooks/{id}/replay", 99999999L)
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WEBHOOK_EVENT_NOT_FOUND"));
    }

    private String webhookBody(long amountCents, boolean success) {
        return """
                {
                  "type": "TRANSACTION",
                  "obj": {
                    "id": %d,
                    "success": %s,
                    "amount_cents": %d,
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
                    "created_at": "%s",
                    "error_occured": %s,
                    "data": { "message": "declined in test" },
                    "order": { "id": %s },
                    "source_data": { "pan": "", "sub_type": "", "type": "" }
                  }
                }
                """.formatted(TXN_ID, success, amountCents, TXN_CREATED_AT, !success, providerOrderId);
    }

    private String hmacFor(long amountCents, boolean success) {
        long providerOrderIdValue = Long.parseLong(providerOrderId);
        String raw = amountCents
                + TXN_CREATED_AT
                + "EGP"
                + (!success)
                + false
                + TXN_ID
                + 1L
                + false
                + true
                + true
                + false
                + true
                + false
                + providerOrderIdValue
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
