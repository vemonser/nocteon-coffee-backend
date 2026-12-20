package com.nocteon.nocteon_api.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.address.entity.Address;
import com.nocteon.nocteon_api.address.repository.AddressRepository;
import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.enums.Provider;
import com.nocteon.nocteon_api.auth.repository.UserRepository;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.cart.entity.Cart;
import com.nocteon.nocteon_api.cart.entity.CartItem;
import com.nocteon.nocteon_api.cart.repository.CartItemRepository;
import com.nocteon.nocteon_api.cart.repository.CartRepository;
import com.nocteon.nocteon_api.category.entity.Category;
import com.nocteon.nocteon_api.category.repository.CategoryRepository;
import com.nocteon.nocteon_api.order.entity.Order;
import com.nocteon.nocteon_api.order.enums.OrderStatus;
import com.nocteon.nocteon_api.order.repository.OrderRepository;
import com.nocteon.nocteon_api.mail.enums.EmailType;
import com.nocteon.nocteon_api.mail.service.BrevoClient;
import com.nocteon.nocteon_api.order.dto.response.OrderPaymentResponse;
import com.nocteon.nocteon_api.order.service.OrderService;
import com.nocteon.nocteon_api.order.service.UnpaidOrderExpiryService;
import com.nocteon.nocteon_api.payment.entity.Payment;
import com.nocteon.nocteon_api.payment.enums.PaymentMethod;
import com.nocteon.nocteon_api.payment.enums.PaymentStatus;
import com.nocteon.nocteon_api.payment.repository.PaymentRepository;
import com.nocteon.nocteon_api.payment.service.PaymentService;
import com.nocteon.nocteon_api.product.entity.Product;
import com.nocteon.nocteon_api.product.entity.ProductVariant;
import com.nocteon.nocteon_api.product.enums.ProductType;
import com.nocteon.nocteon_api.product.repository.ProductRepository;
import com.nocteon.nocteon_api.product.repository.ProductVariantRepository;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * End-to-end ONLINE payment flow with a simulated Paymob boundary and the REAL
 * webhook/HMAC/order/stock code:
 *
 * <p>checkout → PENDING/PENDING → page refresh sees pending → declined attempt
 * stays retryable → retry renews the timeout and returns a new payment URL →
 * success webhook confirms/pays/consumes stock and writes history → refresh
 * sees PAID → retry after paid is refused → duplicate webhook is a no-op.
 * A second test proves an unpaid/declined order is cancelled + released after
 * the unpaid timeout.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class OnlinePaymentFlowIntegrationTest {

    private static final String HMAC_SECRET = "online-flow-integration-secret";
    private static final long TXN_ID = 990074L;
    private static final String TXN_CREATED_AT = "2026-12-07T20:35:58";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private AddressRepository addressRepository;
    @Autowired
    private CategoryRepository categoryRepository;
    @Autowired
    private ProductRepository productRepository;
    @Autowired
    private ProductVariantRepository variantRepository;
    @Autowired
    private CartRepository cartRepository;
    @Autowired
    private CartItemRepository cartItemRepository;
    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private PaymentRepository paymentRepository;
    @Autowired
    private UnpaidOrderExpiryService expiryService;
    @Autowired
    private OrderService orderService;
    @Autowired
    private MeterRegistry meterRegistry;

    @MockitoSpyBean
    private PaymentService paymentService;
    @MockitoBean
    private BrevoClient brevoClient;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
        registry.add("application.paymob.hmac-secret", () -> HMAC_SECRET);
    }

    private String suffix;
    private User customer;
    private Address address;
    private Category category;
    private Product product;
    private ProductVariant variant;
    private Cart cart;

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8);

        customer = userRepository.save(User.builder()
                .username("online-flow-" + suffix)
                .email("online-flow-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("CUSTOMER")
                .enabled(true)
                .isActive(true)
                .build());

        address = addressRepository.save(Address.builder()
                .user(customer)
                .fullName("Online Buyer")
                .phone("+201000000000")
                .street("12 Nile Street")
                .city("Cairo")
                .country("Egypt")
                .postalCode("11511")
                .isDefault(true)
                .build());

        category = categoryRepository.save(
                Category.builder().slug("online-flow-cat-" + suffix).isActive(true).build());
        product = productRepository.save(Product.builder()
                .slug("online-flow-product-" + suffix)
                .category(category)
                .productType(ProductType.COFFEE)
                .isActive(true)
                .build());
        variant = variantRepository.save(ProductVariant.builder()
                .product(product)
                .sku("online-flow-sku-" + suffix)
                .price(new BigDecimal("100.00"))
                .stockQuantity(2)
                .reorderThreshold(1)
                .isActive(true)
                .build());

        cart = cartRepository.save(Cart.builder()
                .user(customer).status("ACTIVE").build());
        cartItemRepository.save(CartItem.builder()
                .cart(cart).productVariant(variant).quantity(1).build());

        // Simulated Paymob boundary: each attempt gets its own PENDING payment
        // row with a unique provider order id and a fresh payment URL.
        lenient().doAnswer(invocation -> {
            Order order = invocation.getArgument(0);
            int attempt = Math.toIntExact(paymentRepository.countByOrderId(order.getId())) + 1;
            long providerOrderId = 900_000L + order.getId() * 10 + attempt;
            String url = "https://pay.test/checkout/" + order.getId() + "/" + attempt;
            paymentRepository.save(Payment.builder()
                    .order(order)
                    .attemptNumber(attempt)
                    .amount(order.getTotalAmount())
                    .currency("EGP")
                    .status(PaymentStatus.PENDING)
                    .providerOrderId(String.valueOf(providerOrderId))
                    .paymentUrl(url)
                    .build());
            return url;
        }).when(paymentService).initiatePayment(
                any(Order.class), anyString(), anyString(), anyString(), anyString());
        lenient().when(brevoClient.sendTransactionalEmail(anyString(), any(), anyMap()))
                .thenReturn("brevo-test-message-id");
    }

    @AfterEach
    void cleanUp() {
        List<Long> orderIds = jdbcTemplate.queryForList(
                "select id from orders where user_id = ?", Long.class, customer.getId());
        for (Long orderId : orderIds) {
            jdbcTemplate.update("delete from email_log where related_entity_type = 'ORDER' and related_entity_id = ?",
                    orderId);
            jdbcTemplate.update("delete from promo_code_redemptions where order_id = ?", orderId);
            jdbcTemplate.update(
                    "delete from notifications where entity_type = 'order' and entity_id = ?", orderId);
            jdbcTemplate.update(
                    "delete from audit_logs where entity_type = 'Order' and entity_id = ?", orderId);
            jdbcTemplate.update("delete from order_status_history where order_id = ?", orderId);
            jdbcTemplate.update("delete from order_items where order_id = ?", orderId);
            jdbcTemplate.update("delete from payments where order_id = ?", orderId);
            jdbcTemplate.update("delete from orders where id = ?", orderId);
        }
        jdbcTemplate.update("delete from audit_logs where entity_type = 'ProductVariant' and entity_id = ?",
                variant.getId());
        jdbcTemplate.update("delete from cart_items where cart_id = ?", cart.getId());
        jdbcTemplate.update("delete from carts where id = ?", cart.getId());
        jdbcTemplate.update("delete from addresses where id = ?", address.getId());
        jdbcTemplate.update("delete from users where id = ?", customer.getId());
        jdbcTemplate.update("delete from inventory_movements where variant_id = ?", variant.getId());
        jdbcTemplate.update("delete from product_variants where id = ?", variant.getId());
        jdbcTemplate.update("delete from products where id = ?", product.getId());
        jdbcTemplate.update("delete from categories where id = ?", category.getId());
    }

    @Test
    @Timeout(value = 120, unit = java.util.concurrent.TimeUnit.SECONDS)
    void onlineCheckoutRefreshFailureRetryAndSuccess() throws Exception {
        // 1. Checkout ONLINE → pending payment URL + reserved stock + converted cart
        long orderId = createOnlineOrder();
        Payment attempt1 = latestPayment(orderId);
        assertThat(attempt1.getAttemptNumber()).isEqualTo(1);
        assertThat(attempt1.getStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.PENDING);
        assertThat(orderPaymentStatus(orderId)).isEqualTo(PaymentStatus.PENDING);
        assertThat(stockAndReserved()).containsExactly(2, 1);
        assertThat(jdbcTemplate.queryForObject("select status from carts where id = ?",
                String.class, cart.getId())).isEqualTo("CONVERTED");
        assertThat(emailStatus(orderId, EmailType.ORDER_CONFIRMATION))
                .as("checkout sends the order confirmation email")
                .isEqualTo("SENT");
        verify(brevoClient).sendTransactionalEmail(
                eq(customer.getEmail()),
                eq(EmailType.ORDER_CONFIRMATION),
                argThat(params -> String.valueOf(params.get("orderUrl"))
                        .endsWith("/account/orders/" + orderId)));
        assertThat(counter("nocteon.payment.checkouts", "method", "ONLINE")).isGreaterThanOrEqualTo(1.0);

        // 2. Page refresh while payment is still pending → orders/me + order detail show PENDING
        mockMvc.perform(get("/api/orders/me").with(user(UserPrincipal.create(customer))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].status").value("PENDING"))
                .andExpect(jsonPath("$.data.content[0].paymentStatus").value("PENDING"));
        mockMvc.perform(get("/api/orders/{id}", orderId).with(user(UserPrincipal.create(customer))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.paymentStatus").value("PENDING"));

        // Reopening the payment link while the attempt is still PENDING is idempotent:
        // same URL, no second Payment row.
        mockMvc.perform(post("/api/orders/{id}/payment/retry", orderId)
                        .with(user(UserPrincipal.create(customer))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.paymentUrl")
                        .value("https://pay.test/checkout/" + orderId + "/1"));
        assertThat(paymentRepository.findByOrderIdOrderByAttemptNumberAsc(orderId)).hasSize(1);
        assertThat(counter("nocteon.payment.retries", "result", "reused")).isGreaterThanOrEqualTo(1.0);

        // Re-posting checkout from a refreshed page is refused by the empty cart.
        mockMvc.perform(post("/api/orders")
                        .with(user(UserPrincipal.create(customer)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"addressId\":" + address.getId() + ",\"paymentMethod\":\"ONLINE\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CART_EMPTY"));

        // 3. First attempt declined → order stays PENDING and retryable; stock still reserved
        long amountCents = amountCents(orderId);
        deliverWebhook(attempt1, amountCents, false);
        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.PENDING);
        assertThat(orderPaymentStatus(orderId)).isEqualTo(PaymentStatus.FAILED);
        assertThat(paymentRepository.findById(attempt1.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.FAILED);
        assertThat(stockAndReserved()).containsExactly(2, 1);
        assertThat(counter("nocteon.payment.webhooks", "outcome", "failed")).isGreaterThanOrEqualTo(1.0);
        assertThat(awaitEmailStatus(orderId, EmailType.PAYMENT_FAILED)).isEqualTo("SENT");
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from email_log where related_entity_type = 'ORDER' "
                        + "and related_entity_id = ? and email_type = 'PAYMENT_FAILED'",
                Integer.class, orderId))
                .as("the declined payment sends the customer a retry email")
                .isEqualTo(1);
        verify(brevoClient).sendTransactionalEmail(
                eq(customer.getEmail()),
                eq(EmailType.PAYMENT_FAILED),
                argThat(params -> String.valueOf(params.get("orderUrl"))
                                .endsWith("/account/orders/" + orderId)
                        && String.valueOf(params.get("retryUrl"))
                                .endsWith("/account/orders/" + orderId + "?retry=1")));

        // A duplicate failure webhook is a no-op and sends no second e-mail.
        deliverWebhook(attempt1, amountCents, false);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from email_log where related_entity_type = 'ORDER' "
                        + "and related_entity_id = ? and email_type = 'PAYMENT_FAILED'",
                Integer.class, orderId))
                .isEqualTo(1);
        verify(brevoClient, times(1)).sendTransactionalEmail(
                eq(customer.getEmail()), eq(EmailType.PAYMENT_FAILED), anyMap());

        mockMvc.perform(get("/api/orders/me").with(user(UserPrincipal.create(customer))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].status").value("PENDING"))
                .andExpect(jsonPath("$.data.content[0].paymentStatus").value("FAILED"));

        // 4. The old order is past its timeout, but RETRY renews the window and returns a link.
        jdbcTemplate.update("update orders set created_at = now() - interval '2 hours', "
                + "payment_attempt_at = now() - interval '2 hours' where id = ?", orderId);

        mockMvc.perform(post("/api/orders/{id}/payment/retry", orderId)
                        .with(user(UserPrincipal.create(customer))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.orderId").value(orderId))
                .andExpect(jsonPath("$.data.paymentUrl").value("https://pay.test/checkout/" + orderId + "/2"));
        // A second click while attempt 2 is PENDING reuses the same link (idempotent).
        mockMvc.perform(post("/api/orders/{id}/payment/retry", orderId)
                        .with(user(UserPrincipal.create(customer))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.paymentUrl").value("https://pay.test/checkout/" + orderId + "/2"));

        List<Payment> payments = paymentRepository.findByOrderIdOrderByAttemptNumberAsc(orderId);
        assertThat(payments).hasSize(2);
        Payment attempt2 = payments.get(1);
        assertThat(attempt2.getAttemptNumber()).isEqualTo(2);
        assertThat(attempt2.getStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(orderPaymentStatus(orderId)).isEqualTo(PaymentStatus.PENDING);
        assertThat(counter("nocteon.payment.retries", "result", "new")).isGreaterThanOrEqualTo(1.0);
        assertThat(jdbcTemplate.queryForObject(
                "select payment_attempt_at > now() - interval '5 minutes' from orders where id = ?",
                Boolean.class, orderId))
                .as("retry renews the unpaid timeout")
                .isTrue();

        expiryService.cancelExpiredUnpaidOrders();
        assertThat(orderStatus(orderId))
                .as("the renewed order is not cancelled mid-payment by the sweep")
                .isEqualTo(OrderStatus.PENDING);
        assertThat(stockAndReserved()).containsExactly(2, 1);

        // 5. Success webhook for attempt 2 → confirmed, paid, stock consumed once
        deliverWebhook(attempt2, amountCents, true);

        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(orderPaymentStatus(orderId)).isEqualTo(PaymentStatus.PAID);
        assertThat(paymentRepository.findById(attempt1.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.FAILED);
        assertThat(paymentRepository.findById(attempt2.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.PAID);
        assertThat(stockAndReserved()).containsExactly(1, 0);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from order_status_history where order_id = ? "
                        + "and from_status = 'PENDING' and to_status = 'CONFIRMED' "
                        + "and changed_by = 'system:payment-webhook'",
                Integer.class, orderId))
                .isEqualTo(1);

        // 6. Refresh after payment → orders/me and order detail show CONFIRMED/PAID
        mockMvc.perform(get("/api/orders/me").with(user(UserPrincipal.create(customer))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.content[0].paymentStatus").value("PAID"));
        mockMvc.perform(get("/api/orders/{id}", orderId).with(user(UserPrincipal.create(customer))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.paymentStatus").value("PAID"));
        assertThat(counter("nocteon.payment.webhooks", "outcome", "success")).isGreaterThanOrEqualTo(1.0);
        assertThat(awaitEmailStatus(orderId, EmailType.PAYMENT_SUCCESS)).isEqualTo("SENT");
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from email_log where related_entity_type = 'ORDER' "
                        + "and related_entity_id = ? and email_type = 'PAYMENT_SUCCESS'",
                Integer.class, orderId))
                .as("the successful payment sends the customer a receipt email")
                .isEqualTo(1);
        verify(brevoClient).sendTransactionalEmail(
                eq(customer.getEmail()),
                eq(EmailType.PAYMENT_SUCCESS),
                argThat(params -> String.valueOf(params.get("orderUrl"))
                        .endsWith("/account/orders/" + orderId)));

        // 7. Retry after paid is refused with a structured 409, and duplicate webhook is a no-op.
        mockMvc.perform(post("/api/orders/{id}/payment/retry", orderId)
                        .with(user(UserPrincipal.create(customer))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_PAYABLE"));

        deliverWebhook(attempt2, amountCents, true);
        assertThat(stockAndReserved())
                .as("duplicate success webhook consumes no second unit")
                .containsExactly(1, 0);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from order_status_history where order_id = ? and to_status = 'CONFIRMED'",
                Integer.class, orderId))
                .isEqualTo(1);
        assertThat(counter("nocteon.payment.webhooks", "outcome", "duplicate")).isGreaterThanOrEqualTo(1.0);
    }

    @Test
    @Timeout(value = 120, unit = java.util.concurrent.TimeUnit.SECONDS)
    void anUnpaidDeclinedOrderIsCancelledAndReleasedByTheTimeoutSweep() throws Exception {
        long orderId = createOnlineOrder();
        Payment attempt1 = latestPayment(orderId);
        deliverWebhook(attempt1, amountCents(orderId), false);
        awaitEmailStatus(orderId, EmailType.PAYMENT_FAILED);

        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.PENDING);
        assertThat(orderPaymentStatus(orderId)).isEqualTo(PaymentStatus.FAILED);
        assertThat(stockAndReserved()).containsExactly(2, 1);

        jdbcTemplate.update("update orders set created_at = now() - interval '2 hours', "
                + "payment_attempt_at = now() - interval '2 hours' where id = ?", orderId);
        expiryService.cancelExpiredUnpaidOrders();

        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.CANCELLED);
        assertThat(orderPaymentStatus(orderId)).isEqualTo(PaymentStatus.FAILED);
        assertThat(stockAndReserved()).as("the reserved unit goes back after the timeout").containsExactly(2, 0);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from order_status_history where order_id = ? "
                        + "and from_status = 'PENDING' and to_status = 'CANCELLED' "
                        + "and changed_by = 'system:expiry-sweep'",
                Integer.class, orderId))
                .isEqualTo(1);

        mockMvc.perform(get("/api/orders/me").with(user(UserPrincipal.create(customer))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.content[0].paymentStatus").value("FAILED"));
    }

    @Test
    @Timeout(value = 120, unit = java.util.concurrent.TimeUnit.SECONDS)
    void twoConcurrentRetriesCreateOnlyOneNewAttempt() throws Exception {
        long orderId = createOnlineOrder();
        Payment attempt1 = latestPayment(orderId);
        deliverWebhook(attempt1, amountCents(orderId), false);
        awaitEmailStatus(orderId, EmailType.PAYMENT_FAILED);

        AtomicInteger initiateCalls = new AtomicInteger();
        CountDownLatch firstInsideInitiate = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch secondEnteredInitiate = new CountDownLatch(1);
        doAnswer(invocation -> {
            int call = initiateCalls.incrementAndGet();
            if (call > 1) {
                // Without serialization the loser reaches Paymob and starts a duplicate attempt.
                secondEnteredInitiate.countDown();
                return "https://pay.test/duplicate/" + call;
            }
            Order order = invocation.getArgument(0);
            int attempt = Math.toIntExact(paymentRepository.countByOrderId(order.getId())) + 1;
            long providerOrderId = 900_000L + order.getId() * 10 + attempt;
            String url = "https://pay.test/checkout/" + order.getId() + "/" + attempt;
            paymentRepository.save(Payment.builder()
                    .order(order)
                    .attemptNumber(attempt)
                    .amount(order.getTotalAmount())
                    .currency("EGP")
                    .status(PaymentStatus.PENDING)
                    .providerOrderId(String.valueOf(providerOrderId))
                    .paymentUrl(url)
                    .build());
            firstInsideInitiate.countDown();
            assertThat(releaseFirst.await(10, TimeUnit.SECONDS)).isTrue();
            return url;
        }).when(paymentService).initiatePayment(
                any(Order.class), anyString(), anyString(), anyString(), anyString());

        UserPrincipal principal = UserPrincipal.create(customer);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch secondStarted = new CountDownLatch(1);
        try {
            Future<OrderPaymentResponse> first = pool.submit(() -> orderService.retryPayment(orderId, principal));
            assertThat(firstInsideInitiate.await(10, TimeUnit.SECONDS))
                    .as("first retry reached payment initiation while holding the order lock")
                    .isTrue();
            Future<OrderPaymentResponse> second = pool.submit(() -> {
                secondStarted.countDown();
                return orderService.retryPayment(orderId, principal);
            });
            assertThat(secondStarted.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(secondEnteredInitiate.await(750, TimeUnit.MILLISECONDS))
                    .as("the second retry waits for the order row lock instead of calling Paymob")
                    .isFalse();
            releaseFirst.countDown();

            OrderPaymentResponse firstResult = first.get(30, TimeUnit.SECONDS);
            OrderPaymentResponse secondResult = second.get(30, TimeUnit.SECONDS);
            String expectedUrl = "https://pay.test/checkout/" + orderId + "/2";
            assertThat(firstResult.getPaymentUrl()).isEqualTo(expectedUrl);
            assertThat(secondResult.getPaymentUrl()).isEqualTo(expectedUrl);
            assertThat(initiateCalls).hasValue(1);

            List<Payment> payments = paymentRepository.findByOrderIdOrderByAttemptNumberAsc(orderId);
            assertThat(payments).hasSize(2);
            assertThat(payments.get(1).getAttemptNumber()).isEqualTo(2);
            assertThat(payments.get(1).getStatus()).isEqualTo(PaymentStatus.PENDING);
        } finally {
            releaseFirst.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void aCashOnDeliveryOrderCannotUseTheOnlineRetryEndpoint() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .with(user(UserPrincipal.create(customer)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"addressId\":" + address.getId()
                                + ",\"paymentMethod\":\"CASH_ON_DELIVERY\"}"))
                .andExpect(status().isCreated());

        Long orderId = jdbcTemplate.queryForObject(
                "select id from orders where user_id = ? order by id desc limit 1",
                Long.class, customer.getId());
        awaitEmailStatus(orderId, EmailType.ORDER_CONFIRMATION);

        mockMvc.perform(post("/api/orders/{id}/payment/retry", orderId)
                        .with(user(UserPrincipal.create(customer))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_PAYABLE"));
    }

    @Test
    void anotherCustomerCannotRetrySomebodyElsesOrder() throws Exception {
        long orderId = createOnlineOrder();
        User intruder = userRepository.save(User.builder()
                .username("online-intruder-" + suffix)
                .email("online-intruder-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("CUSTOMER")
                .enabled(true)
                .isActive(true)
                .build());
        try {
            mockMvc.perform(post("/api/orders/{id}/payment/retry", orderId)
                            .with(user(UserPrincipal.create(intruder))))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
            mockMvc.perform(get("/api/orders/{id}", orderId)
                            .with(user(UserPrincipal.create(intruder))))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
        } finally {
            jdbcTemplate.update("delete from users where id = ?", intruder.getId());
        }
    }

    private long createOnlineOrder() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/orders")
                        .with(user(UserPrincipal.create(customer)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"addressId\":" + address.getId() + ",\"paymentMethod\":\"ONLINE\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.orderId").isNumber())
                .andExpect(jsonPath("$.data.paymentUrl").value(org.hamcrest.Matchers.startsWith("https://pay.test/")))
                .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        long orderId = body.path("data").path("orderId").asLong();
        awaitEmailStatus(orderId, EmailType.ORDER_CONFIRMATION);
        return orderId;
    }

    private Payment latestPayment(long orderId) {
        List<Payment> payments = paymentRepository.findByOrderIdOrderByAttemptNumberAsc(orderId);
        assertThat(payments).isNotEmpty();
        return payments.get(payments.size() - 1);
    }

    private OrderStatus orderStatus(long orderId) {
        return orderRepository.findById(orderId).orElseThrow().getStatus();
    }

    private PaymentStatus orderPaymentStatus(long orderId) {
        return orderRepository.findById(orderId).orElseThrow().getPaymentStatus();
    }

    private List<Integer> stockAndReserved() {
        return jdbcTemplate.queryForObject(
                "select stock_quantity, reserved_quantity from product_variants where id = ?",
                (rs, rowNum) -> List.of(rs.getInt(1), rs.getInt(2)), variant.getId());
    }

    private double counter(String name, String tagKey, String tagValue) {
        Counter counter = meterRegistry.find(name).tag(tagKey, tagValue).counter();
        return counter == null ? 0.0 : counter.count();
    }

    private String awaitEmailStatus(long orderId, EmailType type) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            List<String> statuses = jdbcTemplate.queryForList(
                    "select status from email_log where related_entity_type = 'ORDER' "
                            + "and related_entity_id = ? and email_type = ?",
                    String.class, orderId, type.name());
            if (!statuses.isEmpty()) {
                String status = statuses.get(0);
                if (!"PENDING".equals(status)) {
                    return status;
                }
            }
            Thread.sleep(25);
        }
        return emailStatus(orderId, type);
    }

    private String emailStatus(long orderId, EmailType type) {
        return jdbcTemplate.queryForObject(
                "select status from email_log where related_entity_type = 'ORDER' "
                        + "and related_entity_id = ? and email_type = ?",
                String.class, orderId, type.name());
    }

    private long amountCents(long orderId) {
        return orderRepository.findById(orderId).orElseThrow()
                .getTotalAmount().movePointRight(2).longValueExact();
    }

    private void deliverWebhook(Payment payment, long amountCents, boolean success) throws Exception {
        long providerOrderId = Long.parseLong(payment.getProviderOrderId());
        String body = """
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
                    "order": { "id": %d },
                    "source_data": { "pan": "", "sub_type": "", "type": "" }
                  }
                }
                """.formatted(TXN_ID, success, amountCents, TXN_CREATED_AT, !success, providerOrderId);

        mockMvc.perform(post("/api/orders/payment/webhook")
                        .param("hmac", hmacFor(providerOrderId, amountCents, success))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
    }

    /** Mirrors PaymentService.verifyHmac field order/algorithm. */
    private static String hmacFor(long providerOrderId, long amountCents, boolean success) {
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
                + providerOrderId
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
