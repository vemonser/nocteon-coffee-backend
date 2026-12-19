package com.nocteon.nocteon_api.order;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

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
import com.nocteon.nocteon_api.common.exception.product.InsufficientStockException;
import com.nocteon.nocteon_api.order.dto.request.CreateOrderRequest;
import com.nocteon.nocteon_api.order.dto.response.OrderPaymentResponse;
import com.nocteon.nocteon_api.order.service.OrderService;
import com.nocteon.nocteon_api.payment.enums.PaymentMethod;
import com.nocteon.nocteon_api.product.entity.Product;
import com.nocteon.nocteon_api.product.entity.ProductVariant;
import com.nocteon.nocteon_api.product.enums.ProductType;
import com.nocteon.nocteon_api.product.repository.ProductRepository;
import com.nocteon.nocteon_api.product.repository.ProductVariantRepository;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * Real-database race: two customers each hold one unit of the last unit in
 * stock and submit COD checkout simultaneously.
 *
 * <p>Exactly one order must win; the other must be refused with an
 * insufficient-stock error; stock must end at 0 and reserved at 0, never
 * negative, and only one order row may exist.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
class CheckoutLastUnitRaceIntegrationTest {

    @Autowired private OrderService orderService;
    @Autowired private UserRepository userRepository;
    @Autowired private AddressRepository addressRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductVariantRepository variantRepository;
    @Autowired private CartRepository cartRepository;
    @Autowired private CartItemRepository cartItemRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    private String suffix;
    private Category category;
    private Product product;
    private ProductVariant variant;
    private User customerA;
    private User customerB;
    private Address addressA;
    private Address addressB;
    private Cart cartA;
    private Cart cartB;

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8);

        category = categoryRepository.save(
                Category.builder().slug("last-unit-cat-" + suffix).isActive(true).build());
        product = productRepository.save(Product.builder()
                .slug("last-unit-product-" + suffix)
                .category(category)
                .productType(ProductType.COFFEE)
                .isActive(true)
                .build());
        variant = variantRepository.save(ProductVariant.builder()
                .product(product)
                .sku("last-unit-sku-" + suffix)
                .price(new BigDecimal("120.00"))
                .stockQuantity(1)
                .reorderThreshold(1)
                .isActive(true)
                .build());

        customerA = customer("a");
        customerB = customer("b");
        addressA = addressRepository.save(Address.builder()
                .user(customerA)
                .fullName("Runner A")
                .phone("+201000000001")
                .street("1 Race Street")
                .city("Cairo")
                .country("Egypt")
                .postalCode("11511")
                .isDefault(true)
                .build());
        addressB = addressRepository.save(Address.builder()
                .user(customerB)
                .fullName("Runner B")
                .phone("+201000000002")
                .street("2 Race Street")
                .city("Cairo")
                .country("Egypt")
                .postalCode("11511")
                .isDefault(true)
                .build());

        cartA = cartRepository.save(Cart.builder()
                .user(customerA).status("ACTIVE").lastActivityAt(Instant.now()).build());
        cartB = cartRepository.save(Cart.builder()
                .user(customerB).status("ACTIVE").lastActivityAt(Instant.now()).build());
        cartItemRepository.save(CartItem.builder().cart(cartA).productVariant(variant).quantity(1).build());
        cartItemRepository.save(CartItem.builder().cart(cartB).productVariant(variant).quantity(1).build());
    }

    @AfterEach
    void cleanUp() {
        List<Long> userIds = List.of(customerA.getId(), customerB.getId());
        List<Long> orderIds = jdbcTemplate.queryForList(
                "select id from orders where user_id in (?, ?)", Long.class, userIds.get(0), userIds.get(1));
        for (Long orderId : orderIds) {
            jdbcTemplate.update("delete from notifications where entity_type = 'order' and entity_id = ?", orderId);
            jdbcTemplate.update("delete from audit_logs where entity_type = 'Order' and entity_id = ?", orderId);
            jdbcTemplate.update("delete from order_status_history where order_id = ?", orderId);
            jdbcTemplate.update("delete from order_items where order_id = ?", orderId);
            jdbcTemplate.update("delete from payments where order_id = ?", orderId);
            jdbcTemplate.update("delete from orders where id = ?", orderId);
        }
        jdbcTemplate.update("delete from audit_logs where entity_type = 'ProductVariant' and entity_id = ?",
                variant.getId());
        jdbcTemplate.update("delete from cart_items where cart_id in (?, ?)", cartA.getId(), cartB.getId());
        jdbcTemplate.update("delete from carts where id in (?, ?)", cartA.getId(), cartB.getId());
        jdbcTemplate.update("delete from addresses where id in (?, ?)", addressA.getId(), addressB.getId());
        jdbcTemplate.update("delete from users where id in (?, ?)", userIds.get(0), userIds.get(1));
        jdbcTemplate.update("delete from inventory_movements where variant_id = ?", variant.getId());
        jdbcTemplate.update("delete from product_variants where id = ?", variant.getId());
        jdbcTemplate.update("delete from products where id = ?", product.getId());
        jdbcTemplate.update("delete from categories where id = ?", category.getId());
    }

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void twoCustomersRacingForTheLastUnitProduceOneOrderAndNeverNegativeStock() throws Exception {
        CreateOrderRequest requestA = request(addressA.getId());
        CreateOrderRequest requestB = request(addressB.getId());
        UserPrincipal principalA = UserPrincipal.create(customerA);
        UserPrincipal principalB = UserPrincipal.create(customerB);

        List<Object> outcomes = race(
                () -> orderService.createOrder(requestA, principalA),
                () -> orderService.createOrder(requestB, principalB));

        List<Object> successes = outcomes.stream()
                .filter(OrderPaymentResponse.class::isInstance).toList();
        List<Throwable> failures = outcomes.stream()
                .filter(Throwable.class::isInstance).map(Throwable.class::cast).toList();

        assertThat(successes).as("exactly one buyer gets the last unit").hasSize(1);
        assertThat(failures).as("the other buyer is rejected").hasSize(1);
        assertThat(failures.get(0)).isInstanceOf(InsufficientStockException.class);

        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from orders where user_id in (?, ?)", Integer.class,
                customerA.getId(), customerB.getId()))
                .as("one cart produced one order in the race")
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "select stock_quantity from product_variants where id = ?", Integer.class, variant.getId()))
                .as("stock ends at zero, never negative")
                .isEqualTo(0);
        assertThat(jdbcTemplate.queryForObject(
                "select reserved_quantity from product_variants where id = ?", Integer.class, variant.getId()))
                .as("COD consumed the reservation")
                .isEqualTo(0);
    }

    private CreateOrderRequest request(Long addressId) {
        CreateOrderRequest request = new CreateOrderRequest();
        request.setAddressId(addressId);
        request.setPaymentMethod(PaymentMethod.CASH_ON_DELIVERY);
        return request;
    }

    private User customer(String tag) {
        return userRepository.save(User.builder()
                .username("last-unit-" + tag + "-" + suffix)
                .email("last-unit-" + tag + "-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("CUSTOMER")
                .enabled(true)
                .isActive(true)
                .build());
    }

    @SafeVarargs
    private List<Object> race(Callable<?>... tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.length);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<?> task : tasks) {
                futures.add(pool.submit(() -> {
                    start.await(30, TimeUnit.SECONDS);
                    try {
                        return (Object) task.call();
                    } catch (RuntimeException refused) {
                        return (Object) refused;
                    }
                }));
            }
            start.countDown();
            List<Object> outcomes = new ArrayList<>();
            for (Future<Object> future : futures) {
                outcomes.add(future.get(60, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }
}
