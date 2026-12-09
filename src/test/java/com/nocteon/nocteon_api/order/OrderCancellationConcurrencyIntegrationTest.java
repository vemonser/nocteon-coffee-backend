package com.nocteon.nocteon_api.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.address.entity.Address;
import com.nocteon.nocteon_api.address.repository.AddressRepository;
import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.enums.Provider;
import com.nocteon.nocteon_api.auth.repository.UserRepository;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.category.entity.Category;
import com.nocteon.nocteon_api.category.repository.CategoryRepository;
import com.nocteon.nocteon_api.order.entity.Order;
import com.nocteon.nocteon_api.order.entity.OrderItem;
import com.nocteon.nocteon_api.order.dto.request.UpdateOrderStatusRequest;
import com.nocteon.nocteon_api.order.enums.OrderStatus;
import com.nocteon.nocteon_api.order.repository.OrderItemRepository;
import com.nocteon.nocteon_api.order.repository.OrderRepository;
import com.nocteon.nocteon_api.order.service.OrderStatusService;
import com.nocteon.nocteon_api.payment.enums.PaymentMethod;
import com.nocteon.nocteon_api.payment.enums.PaymentStatus;
import com.nocteon.nocteon_api.product.entity.Product;
import com.nocteon.nocteon_api.product.entity.ProductTranslation;
import com.nocteon.nocteon_api.product.entity.ProductVariant;
import com.nocteon.nocteon_api.product.enums.ProductType;
import com.nocteon.nocteon_api.product.repository.ProductRepository;
import com.nocteon.nocteon_api.product.repository.ProductVariantRepository;
import com.nocteon.nocteon_api.product.service.InventoryMovementService;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * BLA-006 / BLA-007: concurrent cancellations of one order, against the real
 * database and the real HTTP layer.
 *
 * <p>The state machine is a read-then-write. Before the fix it read the order
 * without a lock, so N cancellation requests in flight all read CONFIRMED, all
 * passed {@code CONFIRMED -> CANCELLED}, and each restocked the consumed units
 * and wrote its own history row. The order row is now read FOR UPDATE, so the
 * requests serialize: exactly one makes the transition, the rest read the
 * committed CANCELLED and get a 409.
 *
 * <p>What the test pins, for N = 2 and N = 10:
 *
 * <ul>
 *   <li>exactly one request returns 2xx and the other N-1 return 409;</li>
 *   <li>the shelf grows by the consumed quantity ONCE (1 unit: 4 -> 5);</li>
 *   <li>exactly one ORDER_CANCELLED movement and one CONFIRMED -> CANCELLED
 *       history row exist.</li>
 * </ul>
 *
 * <p>The class is deliberately NOT {@code @Transactional}: separate
 * transactions are the thing under test, and a test-wide transaction would hide
 * the race. Every row it creates is removed again in {@link #cleanUp()}.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class OrderCancellationConcurrencyIntegrationTest {

    private static final String PATH = "/api/dashboard/orders/%d/status";
    private static final String BODY = "{\"status\":\"CANCELLED\",\"reason\":\"race\"}";

    @Autowired
    private MockMvc mockMvc;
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
    private OrderRepository orderRepository;
    @Autowired
    private OrderItemRepository orderItemRepository;
    @Autowired
    private OrderStatusService orderStatusService;
    @Autowired
    private InventoryMovementService inventoryService;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    private String suffix;
    private User admin;
    private User customer;
    private Address address;
    private Category category;
    private Product product;
    private UserPrincipal principal;

    private final List<Long> orderIds = new ArrayList<>();
    private final List<Long> variantIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8);

        admin = userRepository.save(User.builder()
                .username("conc-admin-" + suffix)
                .email("conc-admin-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("ADMIN")
                .enabled(true)
                .build());
        principal = UserPrincipal.create(userRepository.findById(admin.getId()).orElseThrow());

        customer = userRepository.save(User.builder()
                .username("conc-customer-" + suffix)
                .email("conc-customer-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("CUSTOMER")
                .enabled(true)
                .build());

        address = addressRepository.save(Address.builder()
                .user(customer)
                .fullName("Sara Ahmed")
                .phone("+201000000000")
                .street("12 Nile Street")
                .city("Cairo")
                .country("Egypt")
                .postalCode("11511")
                .isDefault(true)
                .build());

        category = categoryRepository.save(
                Category.builder().slug("conc-cat-" + suffix).isActive(true).build());
        product = Product.builder()
                .slug("conc-product-" + suffix)
                .category(category)
                .productType(ProductType.COFFEE)
                .isActive(true)
                .build();
        product.getTranslations().add(ProductTranslation.builder()
                .product(product).language("en").name("Concurrency " + suffix).build());
        product = productRepository.save(product);
    }

    @AfterEach
    void cleanUp() {
        for (Long orderId : orderIds) {
            // returns do not cascade; the rest of the order's children do.
            jdbcTemplate.update(
                    "delete from return_items where order_item_id in "
                            + "(select id from order_items where order_id = ?)", orderId);
            jdbcTemplate.update("delete from returns where order_id = ?", orderId);
            jdbcTemplate.update(
                    "delete from audit_logs where entity_type = 'Order' and entity_id = ?", orderId);
            jdbcTemplate.update("delete from orders where id = ?", orderId);
        }
        for (Long variantId : variantIds) {
            jdbcTemplate.update("delete from inventory_movements where variant_id = ?", variantId);
            jdbcTemplate.update(
                    "delete from audit_logs where entity_type = 'ProductVariant' and entity_id = ?",
                    variantId);
            jdbcTemplate.update("delete from product_variants where id = ?", variantId);
        }
        if (product != null) {
            jdbcTemplate.update("delete from product_translations where product_id = ?", product.getId());
            jdbcTemplate.update("delete from products where id = ?", product.getId());
        }
        if (category != null) {
            jdbcTemplate.update("delete from categories where id = ?", category.getId());
        }
        if (customer != null) {
            jdbcTemplate.update("delete from addresses where user_id = ?", customer.getId());
        }
        if (admin != null && customer != null) {
            jdbcTemplate.update("delete from users where id in (?, ?)", admin.getId(), customer.getId());
        }
    }

    // ─── N = 2 ───────────────────────────────────────────────────────────

    @Test
    void twoConcurrentCancellationsProduceOneTransitionAndOneRestock() throws Exception {
        assertOneWinner(2);
    }

    // ─── N = 10 ──────────────────────────────────────────────────────────

    @Test
    void tenConcurrentCancellationsProduceOneTransitionAndOneRestock() throws Exception {
        assertOneWinner(10);
    }

    // ─── N = 32: a deadlock fails the test instead of hanging the build ──

    /**
     * The same race at a burst size closer to a real dashboard selection. The
     * 120 s ceiling turns a lock convoy or a deadlock into a test failure; the
     * per-future 60 s timeout in {@link #cancelConcurrently(Long, int)} catches
     * a stuck request first.
     */
    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void thirtyTwoConcurrentCancellationsLeaveOneWinnerWithoutADeadlock() throws Exception {
        assertOneWinner(32);
    }

    // ─── the bulk path ───────────────────────────────────────────────────

    /**
     * The bulk endpoint delegates to the same {@code updateStatus}, so it inherits
     * the same row lock: two bulk calls that try to move one order leave exactly
     * one success, one refusal and one history row. (A bulk CANCELLED is not used
     * here: the bulk body carries no {@code reason}, which the cancellation rule
     * requires — a pre-existing gap outside this workstream.)
     */
    @Test
    void theBulkPathUsesTheSameGuard() throws Exception {
        ProductVariant variant = variant("bulk", 5);
        Order order = savedOrder(variant, 1, OrderStatus.PENDING);

        String body = "{\"ids\":[" + order.getId() + "],\"status\":\"CONFIRMED\",\"note\":\"bulk\"}";
        List<String> results = bulkConcurrently(body, 2);
        List<Boolean> successes = results.stream().map(OrderCancellationConcurrencyIntegrationTest::firstRowSucceeded).toList();
        System.out.printf("CONCURRENCY bulk results=%s%n", successes);

        assertThat(successes.stream().filter(Boolean::booleanValue).toList())
                .as("exactly one bulk call moved the order")
                .hasSize(1);
        assertThat(successes.stream().filter(success -> !success).toList())
                .as("the second call was refused as a row, not as a failed batch")
                .hasSize(1);
        assertThat(historyRows(order, "PENDING", "CONFIRMED"))
                .as("one PENDING -> CONFIRMED history row")
                .isEqualTo(1);
    }

    /** The bulk answer is 200 for the batch; the row itself says whether it moved. */
    private static boolean firstRowSucceeded(String responseBody) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper()
                    .readTree(responseBody)
                    .path("data")
                    .get(0)
                    .path("success")
                    .asBoolean();
        } catch (Exception parseFailure) {
            throw new AssertionError("the bulk response does not parse: " + responseBody, parseFailure);
        }
    }

    /**
     * The whole scenario for one N: a 1-unit CONFIRMED order whose unit was
     * consumed, N simultaneous cancellations, then the shelf, the ledger and the
     * timeline.
     */
    private void assertOneWinner(int concurrency) throws Exception {
        ProductVariant variant = variant("race-" + concurrency, 5);
        Order order = savedOrder(variant, 1, OrderStatus.CONFIRMED);

        // The checkout's stock half: 5 -> 4, one ORDER consumption row.
        assertThat(reserve(variant.getId(), 1)).isEqualTo(1);
        assertThat(inventoryService.consumeForOrder(variant.getId(), 1, "buyer", order.getId()))
                .isNotNull();
        assertThat(stockOf(variant)).isEqualTo(4);

        List<Integer> statuses = cancelConcurrently(order.getId(), concurrency);

        assertThat(statuses)
                .as("every request answered: one winner and N-1 conflicts, never a second 2xx")
                .hasSize(concurrency);

        int finalStock = stockOf(variant);
        int restocks = countMovements(variant, "ORDER_CANCELLED");
        int cancellationRows = cancellationHistoryRows(order);
        int totalRows = totalHistoryRows(order);
        System.out.printf("CONCURRENCY cancel N=%-2d statuses=%s stock=%d restockRows=%d cancelHistoryRows=%d%n",
                concurrency, statuses, finalStock, restocks, cancellationRows);

        assertThat(statuses.stream().filter(this::isSuccess).toList())
                .as("exactly one cancellation made the transition")
                .hasSize(1);
        assertThat(statuses.stream().filter(status -> status == 409).toList())
                .as("the losers are refused with 409 by the state machine")
                .hasSize(concurrency - 1);

        assertThat(finalStock)
                .as("the consumed unit came back once, not %d times", concurrency)
                .isEqualTo(5);
        assertThat(restocks)
                .as("one restock row for the order")
                .isEqualTo(1);
        assertThat(cancellationRows)
                .as("one CONFIRMED -> CANCELLED history row")
                .isEqualTo(1);
        assertThat(totalRows)
                .as("creation + one cancellation")
                .isEqualTo(2);
    }

    // ─── concurrency ─────────────────────────────────────────────────────

    /**
     * Fire {@code count} cancellations that all start together, and collect the
     * HTTP status each one answered.
     */
    private List<Integer> cancelConcurrently(Long orderId, int count) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(count);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Callable<Integer>> tasks = new ArrayList<>();
            for (int index = 0; index < count; index++) {
                tasks.add(() -> {
                    start.await();
                    return mockMvc.perform(put(String.format(PATH, orderId))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(BODY)
                                    .with(user(principal)))
                            .andReturn()
                            .getResponse()
                            .getStatus();
                });
            }
            List<Future<Integer>> futures = new ArrayList<>();
            for (Callable<Integer> task : tasks) {
                futures.add(pool.submit(task));
            }
            start.countDown();

            List<Integer> statuses = new ArrayList<>(count);
            for (Future<Integer> future : futures) {
                statuses.add(future.get(60, TimeUnit.SECONDS));
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }

    private boolean isSuccess(int status) {
        return status >= 200 && status < 300;
    }

    /** Two bulk calls that start together; their response bodies are returned. */
    private List<String> bulkConcurrently(String body, int count) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(count);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Callable<String>> tasks = new ArrayList<>();
            for (int index = 0; index < count; index++) {
                tasks.add(() -> {
                    start.await();
                    return mockMvc.perform(put("/api/dashboard/orders/bulk-status")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body)
                                    .with(user(principal)))
                            .andReturn()
                            .getResponse()
                            .getContentAsString();
                });
            }
            List<Future<String>> futures = new ArrayList<>();
            for (Callable<String> task : tasks) {
                futures.add(pool.submit(task));
            }
            start.countDown();

            List<String> bodies = new ArrayList<>(count);
            for (Future<String> future : futures) {
                bodies.add(future.get(60, TimeUnit.SECONDS));
            }
            return bodies;
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * F-04: cancelling an order that already consumed its units must not free
     * the reservations another PENDING order owns.
     */
    @Test
    void cancellingAConsumedOrderDoesNotReleaseAnotherOrdersReservation() throws Exception {
        ProductVariant variant = variant("reservation", 10);

        Order pending = savedOrder(variant, 4, OrderStatus.PENDING);
        assertThat(reserve(variant.getId(), 4)).isEqualTo(1);

        Order confirmed = savedOrder(variant, 3, OrderStatus.CONFIRMED);
        assertThat(reserve(variant.getId(), 3)).isEqualTo(1);
        assertThat(inventoryService.consumeForOrder(variant.getId(), 3, "buyer", confirmed.getId()))
                .isNotNull();

        assertThat(reservedOf(variant)).isEqualTo(4);

        UpdateOrderStatusRequest request = new UpdateOrderStatusRequest();
        request.setStatus(OrderStatus.CANCELLED);
        request.setReason("test cancellation");
        orderStatusService.updateStatus(confirmed.getId(), request, "admin");

        assertThat(reservedOf(variant))
                .as("the other PENDING order still owns its 4 reserved units")
                .isEqualTo(4);
    }

    private int reservedOf(ProductVariant variant) {
        Integer reserved = jdbcTemplate.queryForObject(
                "select reserved_quantity from product_variants where id = ?",
                Integer.class, variant.getId());
        return reserved == null ? 0 : reserved;
    }

    // ─── fixtures ────────────────────────────────────────────────────────

    private ProductVariant variant(String prefix, int stock) {
        ProductVariant variant = variantRepository.save(ProductVariant.builder()
                .product(product)
                .sku("CONC-" + prefix + "-" + suffix)
                .price(new BigDecimal("650.00"))
                .stockQuantity(stock)
                .reorderThreshold(1)
                .isActive(true)
                .version(0L)
                .build());
        variantIds.add(variant.getId());
        return variant;
    }

    private Order savedOrder(ProductVariant variant, int quantity, OrderStatus status) {
        Order order = orderRepository.save(Order.builder()
                .orderNumber("ORD-CONC-" + suffix + "-" + UUID.randomUUID().toString().substring(0, 4))
                .user(customer)
                .address(address)
                .status(status)
                .paymentMethod(PaymentMethod.CASH_ON_DELIVERY)
                .paymentStatus(PaymentStatus.PENDING)
                .totalAmount(variant.getPrice().multiply(BigDecimal.valueOf(quantity)))
                .shippingCost(BigDecimal.ZERO)
                .build());
        orderItemRepository.save(OrderItem.builder()
                .order(order)
                .productVariant(variant)
                .quantity(quantity)
                .unitPrice(variant.getPrice())
                .totalPrice(variant.getPrice().multiply(BigDecimal.valueOf(quantity)))
                .build());
        orderStatusService.recordCreation(order, status, "system");
        orderIds.add(order.getId());
        return order;
    }

    // ─── reads ───────────────────────────────────────────────────────────

    /**
     * The checkout's reservation. {@code reserveStockIfAvailable} is a modifying
     * query, so it needs the transaction the checkout's service would supply.
     */
    private int reserve(Long variantId, int quantity) {
        Integer updated = new TransactionTemplate(transactionManager)
                .execute(status -> variantRepository.reserveStockIfAvailable(variantId, quantity));
        return updated == null ? 0 : updated;
    }

    private int stockOf(ProductVariant variant) {
        return variantRepository.findStockById(variant.getId());
    }

    private int countMovements(ProductVariant variant, String reason) {
        Integer count = jdbcTemplate.queryForObject(
                "select count(*) from inventory_movements where variant_id = ? and reason = ?",
                Integer.class, variant.getId(), reason);
        return count == null ? 0 : count;
    }

    private int cancellationHistoryRows(Order order) {
        return historyRows(order, "CONFIRMED", "CANCELLED");
    }

    private int historyRows(Order order, String from, String to) {
        Integer count = jdbcTemplate.queryForObject(
                "select count(*) from order_status_history "
                        + "where order_id = ? and from_status = ? and to_status = ?",
                Integer.class, order.getId(), from, to);
        return count == null ? 0 : count;
    }

    private int totalHistoryRows(Order order) {
        Integer count = jdbcTemplate.queryForObject(
                "select count(*) from order_status_history where order_id = ?",
                Integer.class, order.getId());
        return count == null ? 0 : count;
    }
}
