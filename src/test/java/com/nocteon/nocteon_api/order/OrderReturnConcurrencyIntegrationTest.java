package com.nocteon.nocteon_api.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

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
 * BLA-012: concurrent returns cannot exceed the ordered quantity, against the
 * real database and the real HTTP layer.
 *
 * <p>Return creation is a read-then-insert: it sums the units already returned
 * on the line and then inserts the new line. Two concurrent returns of 2 on a
 * 2-unit line both read "0 returned", both pass the cap, and together return 4
 * units. Creation now locks the ORDER row FOR UPDATE, so the second caller
 * waits for the first to commit, re-reads the line under the lock and is
 * refused with a 409.
 *
 * <p>What the test pins:
 *
 * <ul>
 *   <li>one POST answers 201 and the other 409;</li>
 *   <li>the return lines on that order item sum to 2, never 4;</li>
 *   <li>approving the one return that exists restocks exactly 2 units.</li>
 * </ul>
 *
 * <p>The class is deliberately NOT {@code @Transactional}: separate
 * transactions are the thing under test. Every row it creates is removed again
 * in {@link #cleanUp()}.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class OrderReturnConcurrencyIntegrationTest {

    private static final String PATH = "/api/dashboard/orders/%d/returns";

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
                .username("ret-conc-admin-" + suffix)
                .email("ret-conc-admin-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("ADMIN")
                .enabled(true)
                .build());
        principal = UserPrincipal.create(userRepository.findById(admin.getId()).orElseThrow());

        customer = userRepository.save(User.builder()
                .username("ret-conc-customer-" + suffix)
                .email("ret-conc-customer-" + suffix + "@example.test")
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
                Category.builder().slug("ret-conc-cat-" + suffix).isActive(true).build());
        product = Product.builder()
                .slug("ret-conc-product-" + suffix)
                .category(category)
                .productType(ProductType.COFFEE)
                .isActive(true)
                .build();
        product.getTranslations().add(ProductTranslation.builder()
                .product(product).language("en").name("Returns " + suffix).build());
        product = productRepository.save(product);
    }

    @AfterEach
    void cleanUp() {
        for (Long orderId : orderIds) {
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

    @Test
    void twoConcurrentReturnsOfTwoOnATwoUnitLineReturnTwoUnitsInTotal() throws Exception {
        ProductVariant variant = variant(5);
        Order order = confirmedOrder(variant, 2);
        long itemId = jdbcTemplate.queryForObject(
                "select id from order_items where order_id = ?", Long.class, order.getId());

        // The checkout: the 2 units left the shelf, so an approval may put 2 back.
        assertThat(reserve(variant.getId(), 2)).isEqualTo(1);
        assertThat(inventoryService.consumeForOrder(variant.getId(), 2, "buyer", order.getId()))
                .isNotNull();
        assertThat(stockOf(variant)).isEqualTo(3);

        String body = "{\"reason\":\"race\",\"items\":[{\"orderItemId\":" + itemId + ",\"quantity\":2}]}";
        List<Integer> statuses = postConcurrently(order.getId(), body, 2);

        assertThat(statuses.stream().filter(status -> status == 201).toList())
                .as("exactly one return was recorded")
                .hasSize(1);
        assertThat(statuses.stream().filter(status -> status == 409).toList())
                .as("the second return is refused by the line's state")
                .hasSize(1);

        assertThat(returnedUnits(itemId))
                .as("2 units ordered, 2 units returned — never 4")
                .isEqualTo(2);
        assertThat(returnRows(order.getId()))
                .as("one return row, not two")
                .isEqualTo(1);

        long returnId = jdbcTemplate.queryForObject(
                "select id from returns where order_id = ?", Long.class, order.getId());
        int approveStatus = mockMvc.perform(post("/api/dashboard/orders/" + order.getId()
                                + "/returns/" + returnId + "/approve")
                        .with(user(principal)))
                .andReturn()
                .getResponse()
                .getStatus();
        assertThat(approveStatus).isEqualTo(200);
        assertThat(stockOf(variant))
                .as("approving the one return restocks its 2 units, not 4")
                .isEqualTo(5);
        System.out.printf("CONCURRENCY returns statuses=%s returnedUnits=%d returnRows=%d stockAfterApproval=%d%n",
                statuses, returnedUnits(itemId), returnRows(order.getId()), stockOf(variant));
    }

    // ─── concurrency ─────────────────────────────────────────────────────

    private List<Integer> postConcurrently(Long orderId, String body, int count) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(count);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Callable<Integer>> tasks = new ArrayList<>();
            for (int index = 0; index < count; index++) {
                tasks.add(() -> {
                    start.await();
                    return mockMvc.perform(post(String.format(PATH, orderId))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body)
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

    // ─── fixtures ────────────────────────────────────────────────────────

    private ProductVariant variant(int stock) {
        ProductVariant variant = variantRepository.save(ProductVariant.builder()
                .product(product)
                .sku("RET-CONC-" + suffix)
                .price(new BigDecimal("650.00"))
                .stockQuantity(stock)
                .reorderThreshold(1)
                .isActive(true)
                .version(0L)
                .build());
        variantIds.add(variant.getId());
        return variant;
    }

    private Order confirmedOrder(ProductVariant variant, int quantity) {
        Order order = orderRepository.save(Order.builder()
                .orderNumber("ORD-RET-CONC-" + suffix)
                .user(customer)
                .address(address)
                .status(OrderStatus.CONFIRMED)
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
        orderStatusService.recordCreation(order, OrderStatus.CONFIRMED, "system");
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

    private int returnedUnits(long orderItemId) {
        Integer units = jdbcTemplate.queryForObject(
                "select coalesce(sum(quantity), 0) from return_items where order_item_id = ?",
                Integer.class, orderItemId);
        return units == null ? 0 : units;
    }

    private int returnRows(Long orderId) {
        Integer rows = jdbcTemplate.queryForObject(
                "select count(*) from returns where order_id = ?", Integer.class, orderId);
        return rows == null ? 0 : rows;
    }
}
