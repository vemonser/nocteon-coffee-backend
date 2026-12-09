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
import com.nocteon.nocteon_api.common.exception.product.CartEmptyException;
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
 * F-07: one cart, one checkout.
 *
 * <p>Two checkouts of the same cart start together. Before the fix the order
 * service read the cart with a plain SELECT, so both transactions saw an ACTIVE
 * cart with one item, both passed the empty-cart guard, and both created an
 * order — the customer was charged twice for one cart and the stock was
 * consumed twice.
 *
 * <p>The cart row is now read FOR UPDATE. The two transactions serialize: the
 * winner converts the cart and clears its items, and the loser re-reads the
 * committed empty cart and is refused.
 *
 * <p>Deliberately NOT {@code @Transactional}: separate transactions are the
 * thing under test. Every row this class creates is removed in {@link #cleanUp()}.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
class CartDoubleCheckoutIntegrationTest {

    @Autowired
    private OrderService orderService;
    @Autowired
    private UserRepository userRepository;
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
    private AddressRepository addressRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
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
                .username("double-checkout-" + suffix)
                .email("double-checkout-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("CUSTOMER")
                .enabled(true)
                .isActive(true)
                .build());

        address = addressRepository.save(Address.builder()
                .user(customer)
                .fullName("Mona Hassan")
                .phone("+201000000000")
                .street("12 Nile Street")
                .city("Cairo")
                .country("Egypt")
                .postalCode("11511")
                .isDefault(true)
                .build());

        category = categoryRepository.save(
                Category.builder().slug("double-cat-" + suffix).isActive(true).build());
        product = productRepository.save(Product.builder()
                .slug("double-product-" + suffix)
                .category(category)
                .productType(ProductType.COFFEE)
                .isActive(true)
                .build());
        variant = variantRepository.save(ProductVariant.builder()
                .product(product)
                .sku("double-sku-" + suffix)
                .price(new BigDecimal("120.00"))
                .stockQuantity(10)
                .reorderThreshold(1)
                .isActive(true)
                .build());

        cart = cartRepository.save(Cart.builder()
                .user(customer)
                .status("ACTIVE")
                .lastActivityAt(Instant.now())
                .build());
        cartItemRepository.save(CartItem.builder()
                .cart(cart)
                .productVariant(variant)
                .quantity(1)
                .build());
    }

    @AfterEach
    void cleanUp() {
        List<Long> orderIds = customer == null
                ? List.of()
                : jdbcTemplate.queryForList(
                        "select id from orders where user_id = ?", Long.class, customer.getId());

        for (Long orderId : orderIds) {
            jdbcTemplate.update("delete from order_status_history where order_id = ?", orderId);
            jdbcTemplate.update("delete from order_items where order_id = ?", orderId);
            jdbcTemplate.update("delete from orders where id = ?", orderId);
        }
        if (variant != null) {
            jdbcTemplate.update("delete from inventory_movements where variant_id = ?", variant.getId());
            jdbcTemplate.update(
                    "delete from audit_logs where entity_type = 'ProductVariant' and entity_id = ?",
                    variant.getId());
        }
        for (Long orderId : orderIds) {
            jdbcTemplate.update(
                    "delete from audit_logs where entity_type = 'Order' and entity_id = ?", orderId);
        }
        if (cart != null) {
            jdbcTemplate.update("delete from cart_items where cart_id = ?", cart.getId());
            jdbcTemplate.update("delete from carts where id = ?", cart.getId());
        }
        if (address != null) {
            jdbcTemplate.update("delete from addresses where id = ?", address.getId());
        }
        if (variant != null) {
            jdbcTemplate.update("delete from product_variants where id = ?", variant.getId());
        }
        if (product != null) {
            jdbcTemplate.update("delete from products where id = ?", product.getId());
        }
        if (category != null) {
            jdbcTemplate.update("delete from categories where id = ?", category.getId());
        }
        if (customer != null) {
            jdbcTemplate.update("delete from users where id = ?", customer.getId());
        }
    }

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void twoSimultaneousCheckoutsOfOneCartProduceOneOrder() throws Exception {
        CreateOrderRequest request = new CreateOrderRequest();
        request.setAddressId(address.getId());
        request.setPaymentMethod(PaymentMethod.CASH_ON_DELIVERY);
        UserPrincipal principal = UserPrincipal.create(customer);

        List<Object> outcomes = raceTwoCheckouts(request, principal);
        List<Throwable> failures = outcomes.stream()
                .filter(Throwable.class::isInstance)
                .map(Throwable.class::cast)
                .toList();

        assertThat(outcomes.stream().filter(outcome -> outcome instanceof OrderPaymentResponse).toList())
                .as("exactly one checkout won the cart")
                .hasSize(1);
        assertThat(failures)
                .as("the other checkout was refused, not served a second order")
                .hasSize(1);
        assertThat(failures.get(0))
                .as("the loser sees the converted cart as empty")
                .isInstanceOf(CartEmptyException.class);

        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from orders where user_id = ?", Integer.class, customer.getId()))
                .as("one cart produced exactly one order")
                .isEqualTo(1);

        assertThat(jdbcTemplate.queryForObject(
                "select stock_quantity from product_variants where id = ?",
                Integer.class, variant.getId()))
                .as("COD consumed the single unit exactly once")
                .isEqualTo(9);

        assertThat(jdbcTemplate.queryForObject(
                "select status from carts where id = ?", String.class, cart.getId()))
                .as("the cart was converted by the winning checkout")
                .isEqualTo("CONVERTED");
    }

    /**
     * Fire both checkouts together and collect either the result or the
     * exception each one produced.
     */
    private List<Object> raceTwoCheckouts(CreateOrderRequest request, UserPrincipal principal)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Callable<Object>> tasks = new ArrayList<>();
            for (int index = 0; index < 2; index++) {
                tasks.add(() -> {
                    start.await(30, TimeUnit.SECONDS);
                    try {
                        return (Object) orderService.createOrder(request, principal);
                    } catch (RuntimeException refused) {
                        return (Object) refused;
                    }
                });
            }

            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> task : tasks) {
                futures.add(pool.submit(task));
            }
            start.countDown();

            List<Object> outcomes = new ArrayList<>(futures.size());
            for (Future<Object> future : futures) {
                outcomes.add(future.get(60, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }
}
