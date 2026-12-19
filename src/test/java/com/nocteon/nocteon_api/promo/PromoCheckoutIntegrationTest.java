package com.nocteon.nocteon_api.promo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import com.nocteon.nocteon_api.order.dto.request.UpdateOrderStatusRequest;
import com.nocteon.nocteon_api.order.enums.OrderStatus;
import com.nocteon.nocteon_api.order.repository.OrderRepository;
import com.nocteon.nocteon_api.order.service.OrderStatusService;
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
import com.nocteon.nocteon_api.promoCode.entity.PromoCode;
import com.nocteon.nocteon_api.promoCode.enums.PromoCodeDiscountType;
import com.nocteon.nocteon_api.promoCode.enums.PromoScopeType;
import com.nocteon.nocteon_api.promoCode.repository.PromoCodeRepository;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * QA-022 / QA-006 / QA-007 at the real checkout route: promo redemptions are
 * created for every payment method, released when the checkout dies, and an
 * invalid promo is a client refusal rather than a 500.
 *
 * <p>PaymentService is replaced with a mock only for its OUTBOUND gateway call
 * ({@code initiatePayment}); the promo, order, cart and shipping code under test
 * is the real application code against the real database. The webhook half of
 * the release is covered by {@code LatePaymentCaptureIntegrationTest}, where the
 * real PaymentService handles the callback.
 *
 * <p>Not {@code @Transactional}: each HTTP checkout commits and must be visible
 * to the next request. Fixtures are removed in {@link #cleanUp()}.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class PromoCheckoutIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();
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
    private PromoCodeRepository promoCodeRepository;
    @Autowired
    private UnpaidOrderExpiryService expiryService;
    @Autowired
    private OrderStatusService orderStatusService;

    /**
     * A spy, not a full mock: only the OUTBOUND gateway entry point is stubbed.
     * The inbound webhook keeps the real implementation, so the failure-release
     * path is exercised end to end.
     */
    @MockitoSpyBean
    private PaymentService paymentService;

    private static final String HMAC_SECRET = "promo-failure-integration-secret";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
        registry.add("application.paymob.hmac-secret", () -> HMAC_SECRET);
    }

    private String suffix;
    private Category category;
    private Product product;
    private ProductVariant variant;

    private User customerA;
    private User customerB;
    private User customerC;
    private final Map<Long, Address> addresses = new HashMap<>();

    private final List<Long> orderIds = new ArrayList<>();
    private final List<Long> cartIds = new ArrayList<>();
    private final List<Long> promoIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8);

        category = categoryRepository.save(
                Category.builder().slug("promo-cat-" + suffix).isActive(true).build());
        product = productRepository.save(Product.builder()
                .slug("promo-product-" + suffix)
                .category(category)
                .productType(ProductType.COFFEE)
                .isActive(true)
                .build());
        variant = variantRepository.save(ProductVariant.builder()
                .product(product)
                .sku("promo-sku-" + suffix)
                .price(new BigDecimal("100.00"))
                .stockQuantity(20)
                .reorderThreshold(1)
                .isActive(true)
                .build());

        customerA = customer("a");
        customerB = customer("b");
        customerC = customer("c");

        lenient().doReturn("https://pay.test/checkout").when(paymentService).initiatePayment(
                any(Order.class), anyString(), anyString(), anyString(), anyString());
    }

    @AfterEach
    void cleanUp() {
        List<User> customers = List.of(customerA, customerB, customerC);
        List<Long> userIds = customers.stream()
                .filter(java.util.Objects::nonNull)
                .map(User::getId)
                .toList();

        // Include orders this test created but never got to record: an unexpected
        // success (the before-fix behaviour) leaves an order whose id never reached
        // orderIds. Cleanup must still remove it, or the variant cannot be deleted.
        List<Long> allOrderIds = new ArrayList<>(orderIds);
        if (!userIds.isEmpty()) {
            allOrderIds.addAll(jdbcTemplate.queryForList(
                    "select id from orders where user_id in (" + placeholders(userIds.size()) + ")",
                    Long.class, userIds.toArray()));
        }
        for (Long orderId : allOrderIds.stream().distinct().toList()) {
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
        for (Long cartId : cartIds) {
            jdbcTemplate.update("delete from cart_items where cart_id = ?", cartId);
        }
        for (Long promoId : promoIds) {
            jdbcTemplate.update("delete from promo_codes where id = ?", promoId);
        }
        if (variant != null) {
            jdbcTemplate.update("delete from inventory_movements where variant_id = ?", variant.getId());
            jdbcTemplate.update("delete from product_variants where id = ?", variant.getId());
        }
        if (product != null) {
            jdbcTemplate.update("delete from products where id = ?", product.getId());
        }
        if (category != null) {
            jdbcTemplate.update("delete from categories where id = ?", category.getId());
        }
        for (User customer : customers) {
            if (customer != null) {
                jdbcTemplate.update("delete from cart_items where cart_id in "
                        + "(select id from carts where user_id = ?)", customer.getId());
                jdbcTemplate.update("delete from carts where user_id = ?", customer.getId());
                jdbcTemplate.update("delete from addresses where user_id = ?", customer.getId());
                jdbcTemplate.update("delete from users where id = ?", customer.getId());
            }
        }
    }

    private static String placeholders(int count) {
        return String.join(",", java.util.Collections.nCopies(count, "?"));
    }

    // ─── QA-022: ONLINE records a redemption at creation ──────────────────

    @Test
    void onlineOrderRecordsOneRedemptionAtCreation() throws Exception {
        PromoCode promo = savePromo("ONLINE-" + suffix, 10, 1, 1, null,
                Instant.now().minusSeconds(3600), Instant.now().plusSeconds(3600));

        cartFor(customerA);
        long orderId = createOrder(customerA, PaymentMethod.ONLINE, promo.getCode(), 201);

        assertThat(redemptionRows(orderId))
                .as("an ONLINE order that applies a promo records exactly one redemption (BR-025)")
                .isEqualTo(1);
    }

    @Test
    void secondOnlineOrderIsRefusedAtTheTotalCap() throws Exception {
        PromoCode promo = savePromo("CAP-" + suffix, 10, 1, 1, null,
                Instant.now().minusSeconds(3600), Instant.now().plusSeconds(3600));

        cartFor(customerA);
        createOrder(customerA, PaymentMethod.ONLINE, promo.getCode(), 201);

        cartFor(customerB);
        createOrder(customerB, PaymentMethod.ONLINE, promo.getCode(), 409);

        assertThat(orderCount(customerB))
                .as("the cap refusal creates no order")
                .isZero();
    }

    @Test
    void thirdOnlineOrderByTheSameCustomerIsRefusedAtThePerUserCap() throws Exception {
        PromoCode promo = savePromo("USER-" + suffix, 10, 10, 1, null,
                Instant.now().minusSeconds(3600), Instant.now().plusSeconds(3600));

        cartFor(customerA);
        createOrder(customerA, PaymentMethod.ONLINE, promo.getCode(), 201);

        addToCart(customerA);
        createOrder(customerA, PaymentMethod.ONLINE, promo.getCode(), 409);

        assertThat(orderCount(customerA)).isEqualTo(1);
    }

    @Test
    void unpaidExpiryReleasesTheRedemptionSoARetrySucceeds() throws Exception {
        PromoCode promo = savePromo("EXPIRE-" + suffix, 10, 1, 1, null,
                Instant.now().minusSeconds(3600), Instant.now().plusSeconds(3600));

        cartFor(customerA);
        long firstOrder = createOrder(customerA, PaymentMethod.ONLINE, promo.getCode(), 201);
        assertThat(redemptionRows(firstOrder)).isEqualTo(1);

        // Make the checkout old enough for the real sweep to pick it up
        // (the sweep measures the timeout from payment_attempt_at/created_at).
        jdbcTemplate.update("update orders set created_at = now() - interval '2 hours', "
                + "payment_attempt_at = now() - interval '2 hours' where id = ?",
                firstOrder);

        expiryService.cancelExpiredUnpaidOrders();

        assertThat(orderRepository.findById(firstOrder).orElseThrow().getStatus())
                .isEqualTo(OrderStatus.CANCELLED);
        assertThat(activeRedemptionRows(firstOrder))
                .as("the abandoned checkout no longer counts against the cap")
                .isZero();

        // The customer tries again: the released redemption must not block them.
        addToCart(customerA);
        long retryOrder = createOrder(customerA, PaymentMethod.ONLINE, promo.getCode(), 201);
        assertThat(activeRedemptionRows(retryOrder)).isEqualTo(1);
    }

    @Test
    void failedPaymentStaysRetryableAndExpiryReleasesTheRedemption() throws Exception {
        PromoCode promo = savePromo("FAIL-" + suffix, 10, 1, 1, null,
                Instant.now().minusSeconds(3600), Instant.now().plusSeconds(3600));

        cartFor(customerA);
        long firstOrder = createOrder(customerA, PaymentMethod.ONLINE, promo.getCode(), 201);
        assertThat(redemptionRows(firstOrder)).isEqualTo(1);

        // The mock gateway never created a payment row; the real webhook needs one.
        Order order = orderRepository.findById(firstOrder).orElseThrow();
        paymentRepository.save(Payment.builder()
                .order(order)
                .amount(order.getTotalAmount())
                .currency("EGP")
                .status(PaymentStatus.PENDING)
                .attemptNumber(1)
                .providerOrderId(String.valueOf(firstOrder))
                .build());

        deliverFailureWebhook(firstOrder);

        Order afterFailure = orderRepository.findById(firstOrder).orElseThrow();
        assertThat(afterFailure.getStatus())
                .as("a declined attempt leaves the order pending so the buyer can retry")
                .isEqualTo(OrderStatus.PENDING);
        assertThat(afterFailure.getPaymentStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from order_status_history where order_id = ? "
                        + "and from_status = 'PENDING' and to_status = 'CANCELLED'",
                Integer.class, firstOrder))
                .as("status did not change, so no status history was written")
                .isZero();
        assertThat(activeRedemptionRows(firstOrder))
                .as("the promo stays held while the order can still be paid")
                .isEqualTo(1);

        // Only the unpaid timeout cancels the order, restores stock and releases the promo.
        jdbcTemplate.update("update orders set created_at = now() - interval '2 hours', "
                + "payment_attempt_at = now() - interval '2 hours' where id = ?", firstOrder);
        expiryService.cancelExpiredUnpaidOrders();

        assertThat(orderRepository.findById(firstOrder).orElseThrow().getStatus())
                .isEqualTo(OrderStatus.CANCELLED);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from order_status_history where order_id = ? "
                        + "and from_status = 'PENDING' and to_status = 'CANCELLED' "
                        + "and changed_by = 'system:expiry-sweep'",
                Integer.class, firstOrder))
                .as("the expiry sweep writes the cancellation history")
                .isEqualTo(1);
        assertThat(activeRedemptionRows(firstOrder))
                .as("the cancelled order releases its promo redemption")
                .isZero();

        // The same customer tries again: the released row must not block the cap.
        addToCart(customerA);
        long retryOrder = createOrder(customerA, PaymentMethod.ONLINE, promo.getCode(), 201);
        assertThat(activeRedemptionRows(retryOrder)).isEqualTo(1);
    }

    @Test
    void staffCancellationReleasesTheRedemptionAndAllowsAnotherOrder() throws Exception {
        PromoCode promo = savePromo("CANCEL-" + suffix, 10, 1, 1, null,
                Instant.now().minusSeconds(3600), Instant.now().plusSeconds(3600));

        cartFor(customerC);
        long orderId = createOrder(customerC, PaymentMethod.CASH_ON_DELIVERY, promo.getCode(), 201);
        assertThat(redemptionRows(orderId)).isEqualTo(1);

        UpdateOrderStatusRequest cancel = new UpdateOrderStatusRequest();
        cancel.setStatus(OrderStatus.CANCELLED);
        cancel.setReason("Customer asked to cancel");
        orderStatusService.updateStatusForAdmin(orderId, cancel, "staff@example.test");

        assertThat(orderRepository.findById(orderId).orElseThrow().getStatus())
                .isEqualTo(OrderStatus.CANCELLED);
        assertThat(activeRedemptionRows(orderId))
                .as("a cancelled order releases its promo redemption")
                .isZero();

        addToCart(customerC);
        long retryOrder = createOrder(customerC, PaymentMethod.CASH_ON_DELIVERY, promo.getCode(), 201);
        assertThat(activeRedemptionRows(retryOrder)).isEqualTo(1);
    }

    // ─── QA-022: COD keeps exactly one redemption ─────────────────────────

    @Test
    void codOrderStillRecordsExactlyOneRedemption() throws Exception {
        PromoCode promo = savePromo("COD-" + suffix, 10, 1, 1, null,
                Instant.now().minusSeconds(3600), Instant.now().plusSeconds(3600));

        cartFor(customerC);
        long orderId = createOrder(customerC, PaymentMethod.CASH_ON_DELIVERY, promo.getCode(), 201);

        assertThat(redemptionRows(orderId)).isEqualTo(1);

        Integer rows = jdbcTemplate.queryForObject(
                "select count(*) from promo_code_redemptions where promo_code_id = ?",
                Integer.class, promo.getId());
        assertThat(rows)
                .as("one COD order is one redemption, not two")
                .isEqualTo(1);
    }

    // ─── QA-006 / QA-007: a refused checkout is a 4xx, never a 500 ────────

    @Test
    void expiredPromoIsA400AndCreatesNoOrder() throws Exception {
        PromoCode promo = savePromo("EXPIRED-" + suffix, 10, 100, 5, null,
                Instant.now().minus(2, ChronoUnit.DAYS), Instant.now().minus(1, ChronoUnit.DAYS));

        cartFor(customerC);
        createOrder(customerC, PaymentMethod.CASH_ON_DELIVERY, promo.getCode(), 400);

        assertThat(orderCount(customerC)).isZero();
    }

    @Test
    void belowMinimumPromoIsA400AndCreatesNoOrder() throws Exception {
        PromoCode promo = savePromo("MIN-" + suffix, 10, 100, 5, new BigDecimal("9999.00"),
                Instant.now().minusSeconds(3600), Instant.now().plusSeconds(3600));

        cartFor(customerC);
        createOrder(customerC, PaymentMethod.CASH_ON_DELIVERY, promo.getCode(), 400);

        assertThat(orderCount(customerC)).isZero();
    }

    @Test
    void exhaustedPromoIsA409AndCreatesNoOrder() throws Exception {
        PromoCode promo = savePromo("GONE-" + suffix, 10, 0, 5, null,
                Instant.now().minusSeconds(3600), Instant.now().plusSeconds(3600));

        cartFor(customerC);
        createOrder(customerC, PaymentMethod.CASH_ON_DELIVERY, promo.getCode(), 409);

        assertThat(orderCount(customerC)).isZero();
    }

    @Test
    void unknownPromoIsA400AndCreatesNoOrder() throws Exception {
        cartFor(customerC);
        createOrder(customerC, PaymentMethod.CASH_ON_DELIVERY, "NOPE-" + suffix, 400);

        assertThat(orderCount(customerC)).isZero();
    }

    @Test
    void unknownShippingCityIsA400AndCreatesNoOrder() throws Exception {
        cartFor(customerC, "Atlantis");
        createOrder(customerC, PaymentMethod.CASH_ON_DELIVERY, null, 400);

        assertThat(orderCount(customerC)).isZero();
    }

    // ─── fixtures ─────────────────────────────────────────────────────────

    private User customer(String tag) {
        return userRepository.save(User.builder()
                .username("promo-" + tag + "-" + suffix)
                .email("promo-" + tag + "-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("CUSTOMER")
                .enabled(true)
                .build());
    }

    private PromoCode savePromo(String code, int percent, int maxTotal, int maxPerUser,
            BigDecimal minOrder, Instant from, Instant until) {
        PromoCode promo = promoCodeRepository.save(PromoCode.builder()
                .code(code)
                .discountType(PromoCodeDiscountType.PERCENTAGE)
                .discountValue(BigDecimal.valueOf(percent))
                .scopeType(PromoScopeType.GLOBAL)
                .minOrderAmount(minOrder)
                .maxTotalRedemptions(maxTotal)
                .maxRedemptionsPerUser(maxPerUser)
                .validFrom(from)
                .validUntil(until)
                .active(true)
                .build());
        promoIds.add(promo.getId());
        return promo;
    }

    private void cartFor(User customer) {
        cartFor(customer, "Cairo");
    }

    private void cartFor(User customer, String city) {
        Address address = addressRepository.save(Address.builder()
                .user(customer)
                .fullName("Promo Customer")
                .phone("+201000000000")
                .street("12 Nile Street")
                .city(city)
                .country("Egypt")
                .postalCode("11511")
                .isDefault(true)
                .build());
        addresses.put(customer.getId(), address);

        Cart cart = cartRepository.save(Cart.builder()
                .user(customer)
                .status("ACTIVE")
                .build());
        cartIds.add(cart.getId());
        cartItemRepository.save(CartItem.builder()
                .cart(cart)
                .productVariant(variant)
                .quantity(1)
                .build());
    }

    /** Adds another unit to the customer's existing cart (a retry after release). */
    private void addToCart(User customer) {
        Cart cart = cartRepository.findByUserId(customer.getId()).orElseThrow();
        cartItemRepository.save(CartItem.builder()
                .cart(cart)
                .productVariant(variant)
                .quantity(1)
                .build());
    }

    private long createOrder(User customer, PaymentMethod method, String promoCode, int expectedStatus)
            throws Exception {
        Address address = addresses.get(customer.getId());
        String body = """
                {"addressId": %d, "paymentMethod": "%s"%s}
                """.formatted(
                address.getId(),
                method.name(),
                promoCode == null ? "" : ", \"promoCode\": \"" + promoCode + "\"");

        MvcResult result = mockMvc.perform(post("/api/orders")
                        .with(user(UserPrincipal.create(customer)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().is(expectedStatus))
                .andReturn();

        if (expectedStatus != 201) {
            return -1L;
        }

        JsonNode response = objectMapper.readTree(result.getResponse().getContentAsString());
        long orderId = response.path("data").path("orderId").asLong();
        orderIds.add(orderId);
        return orderId;
    }

    private void deliverFailureWebhook(long orderId) throws Exception {
        long amountCents = orderRepository.findById(orderId).orElseThrow()
                .getTotalAmount().multiply(BigDecimal.valueOf(100)).longValue();

        String body = """
                {
                  "type": "TRANSACTION",
                  "obj": {
                    "id": 990075,
                    "success": false,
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
                    "created_at": "2026-12-07T20:35:58",
                    "error_occured": true,
                    "data": { "message": "declined in test" },
                    "order": { "id": %d },
                    "source_data": { "pan": "", "sub_type": "", "type": "" }
                  }
                }
                """.formatted(amountCents, orderId);

        mockMvc.perform(post("/api/orders/payment/webhook")
                        .param("hmac", failureHmac(orderId, amountCents))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
    }

    /** Mirrors PaymentService.verifyHmac for the failure payload above. */
    private static String failureHmac(long orderId, long amountCents) {
        String raw = amountCents
                + "2026-12-07T20:35:58"
                + "EGP"
                + true
                + false
                + 990075L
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
                + false;
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(HMAC_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            return HexFormat.of().formatHex(mac.doFinal(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("cannot compute test HMAC", e);
        }
    }

    private int redemptionRows(long orderId) {
        Integer count = jdbcTemplate.queryForObject(
                "select count(*) from promo_code_redemptions where order_id = ?",
                Integer.class, orderId);
        return count == null ? 0 : count;
    }

    private int activeRedemptionRows(long orderId) {
        Integer count = jdbcTemplate.queryForObject(
                "select count(*) from promo_code_redemptions where order_id = ? and released_at is null",
                Integer.class, orderId);
        return count == null ? 0 : count;
    }

    private int orderCount(User customer) {
        Integer count = jdbcTemplate.queryForObject(
                "select count(*) from orders where user_id = ?", Integer.class, customer.getId());
        return count == null ? 0 : count;
    }
}
