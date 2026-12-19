package com.nocteon.nocteon_api.cart;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.enums.Provider;
import com.nocteon.nocteon_api.auth.repository.UserRepository;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.cart.dto.request.CartItemRequest;
import com.nocteon.nocteon_api.cart.dto.response.CartResponse;
import com.nocteon.nocteon_api.cart.service.CartService;
import com.nocteon.nocteon_api.category.entity.Category;
import com.nocteon.nocteon_api.common.exception.product.InsufficientStockException;
import com.nocteon.nocteon_api.category.repository.CategoryRepository;
import com.nocteon.nocteon_api.product.entity.Product;
import com.nocteon.nocteon_api.product.entity.ProductVariant;
import com.nocteon.nocteon_api.product.enums.ProductType;
import com.nocteon.nocteon_api.product.repository.ProductRepository;
import com.nocteon.nocteon_api.product.repository.ProductVariantRepository;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * QA-102: a user who has never had a cart can open it and add an item.
 *
 * <p>Before the fix, {@code carts.status} was left NULL by
 * {@code @SuperBuilder} (Lombok ignores a plain field initializer) and
 * {@code getCart} ran in a read-only transaction, so the first INSERT failed:
 * {@code GET /api/cart} answered 500 and {@code POST /api/cart/items}
 * answered 409 "Duplicate entry" (the generic DataIntegrityViolation mapping).
 *
 * <p>Fixtures use two fresh users with NO cart row; the precondition is
 * asserted in each test so a green run cannot come from a seeded cart.
 * Not {@code @Transactional}: the requests commit and must be visible to the
 * assertions.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class CartFirstAccessIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private CategoryRepository categoryRepository;
    @Autowired
    private ProductRepository productRepository;
    @Autowired
    private ProductVariantRepository variantRepository;
    @Autowired
    private CartService cartService;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    private String suffix;
    private User customerA;
    private User customerB;
    private Category category;
    private Product product;
    private ProductVariant variant;

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8);

        category = categoryRepository.save(
                Category.builder().slug("cart-cat-" + suffix).isActive(true).build());
        product = productRepository.save(Product.builder()
                .slug("cart-product-" + suffix)
                .category(category)
                .productType(ProductType.COFFEE)
                .isActive(true)
                .build());
        variant = variantRepository.save(ProductVariant.builder()
                .product(product)
                .sku("cart-sku-" + suffix)
                .price(new BigDecimal("120.00"))
                .stockQuantity(10)
                .reorderThreshold(1)
                .isActive(true)
                .build());

        customerA = customer("a");
        customerB = customer("b");
    }

    @AfterEach
    void cleanUp() {
        for (User customer : List.of(customerA, customerB)) {
            if (customer == null || customer.getId() == null) continue;
            jdbcTemplate.update(
                    "delete from cart_items where cart_id in (select id from carts where user_id = ?)",
                    customer.getId());
            jdbcTemplate.update("delete from carts where user_id = ?", customer.getId());
            jdbcTemplate.update("delete from users where id = ?", customer.getId());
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
    }

    @Test
    void aUserWithNoCartGetsAnEmptyCartOnFirstAccess() throws Exception {
        assertThat(cartIdOf(customerA)).as("the fixture user starts without a cart").isNull();

        mockMvc.perform(get("/api/cart")
                        .with(user(UserPrincipal.create(customerA))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").isNumber())
                .andExpect(jsonPath("$.data.items.length()").value(0))
                .andExpect(jsonPath("$.data.itemCount").value(0))
                .andExpect(jsonPath("$.data.total").value(0));

        Long cartId = cartIdOf(customerA);
        assertThat(cartId).as("GET /api/cart persists the caller's cart").isNotNull();
        assertThat(jdbcTemplate.queryForObject(
                "select status from carts where id = ?", String.class, cartId))
                .as("the created cart carries the NOT NULL status")
                .isEqualTo("ACTIVE");
    }

    @Test
    void addingMoreThanAvailableStockReturnsStructuredInsufficientStockError() throws Exception {
        jdbcTemplate.update("update product_variants set reserved_quantity = 3 where id = ?",
                variant.getId());

        mockMvc.perform(post("/api/cart/items")
                        .with(user(UserPrincipal.create(customerA)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variantId\": " + variant.getId() + ", \"quantity\": 8}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_STOCK"))
                .andExpect(jsonPath("$.details.availableQuantity").value(7))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void addingAnUnknownVariantReturnsVariantNotFoundCode() throws Exception {
        mockMvc.perform(post("/api/cart/items")
                        .with(user(UserPrincipal.create(customerA)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variantId\": 999999999, \"quantity\": 1}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("VARIANT_NOT_FOUND"));
    }

    @Test
    void aUserWithNoCartCanAddAnItemAsTheFirstAction() throws Exception {
        assertThat(cartIdOf(customerB)).as("the fixture user starts without a cart").isNull();

        mockMvc.perform(post("/api/cart/items")
                        .with(user(UserPrincipal.create(customerB)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variantId\": " + variant.getId() + ", \"quantity\": 1}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.itemCount").value(1))
                .andExpect(jsonPath("$.data.items[0].variantId").value(variant.getId()))
                .andExpect(jsonPath("$.data.items[0].quantity").value(1));

        Long cartId = cartIdOf(customerB);
        assertThat(cartId).as("the cart is created by the first add").isNotNull();
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from cart_items where cart_id = ?", Integer.class, cartId))
                .isEqualTo(1);
    }

    private CartItemRequest item(int quantity) {
        CartItemRequest request = new CartItemRequest();
        request.setVariantId(variant.getId());
        request.setQuantity(quantity);
        return request;
    }

    @Test
    void twoConcurrentFirstCartAccessesCreateExactlyOneCart() throws Exception {
        UserPrincipal principal = UserPrincipal.create(customerA);
        assertThat(cartIdOf(customerA)).isNull();

        List<Object> outcomes = runConcurrently(
                () -> cartService.getCart(principal),
                () -> cartService.getCart(principal));

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome).isNotInstanceOf(Throwable.class));
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from carts where user_id = ?", Integer.class, customerA.getId()))
                .isEqualTo(1);
    }

    @Test
    void twoConcurrentAddsOfTheSameVariantProduceOneLineWithSummedQuantity() throws Exception {
        UserPrincipal principal = UserPrincipal.create(customerB);
        assertThat(cartIdOf(customerB)).isNull();

        List<Object> outcomes = runConcurrently(
                () -> cartService.addItem(item(1), principal),
                () -> cartService.addItem(item(1), principal));

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome).isNotInstanceOf(Throwable.class));
        Long cartId = cartIdOf(customerB);
        assertThat(cartId).isNotNull();
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from cart_items where cart_id = ?", Integer.class, cartId))
                .as("one line, not duplicate rows")
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "select quantity from cart_items where cart_id = ?", Integer.class, cartId))
                .as("both increments survived the lock")
                .isEqualTo(2);
    }

    @Test
    void updatingQuantityAboveAvailableStockIsRejected() throws Exception {
        UserPrincipal principal = UserPrincipal.create(customerA);
        CartResponse added = cartService.addItem(item(5), principal);
        Long itemId = added.getItems().get(0).getId();
        jdbcTemplate.update("update product_variants set stock_quantity = 5 where id = ?", variant.getId());

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> cartService.updateItem(itemId, 10, principal))
                .isInstanceOfSatisfying(InsufficientStockException.class, ex ->
                        assertThat(ex.getAvailableQuantity()).isEqualTo(5));

        assertThat(cartItemRepositoryQuantity(customerA)).isEqualTo(5);
    }

    @Test
    void addingToAnExistingLineBeyondAvailableStockIsRejected() throws Exception {
        UserPrincipal principal = UserPrincipal.create(customerB);
        jdbcTemplate.update("update product_variants set reserved_quantity = 3 where id = ?", variant.getId());
        cartService.addItem(item(5), principal);

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> cartService.addItem(item(4), principal))
                .isInstanceOfSatisfying(InsufficientStockException.class, ex ->
                        assertThat(ex.getAvailableQuantity()).isEqualTo(7));

        assertThat(cartItemRepositoryQuantity(customerB)).isEqualTo(5);
    }

    @Test
    void addingAnItemToAConvertedCartReactivatesIt() throws Exception {
        UserPrincipal principal = UserPrincipal.create(customerA);
        cartService.getCart(principal);
        Long cartId = cartIdOf(customerA);
        jdbcTemplate.update("update carts set status = 'CONVERTED', converted_order_id = 77 where id = ?", cartId);

        cartService.addItem(item(1), principal);

        assertThat(jdbcTemplate.queryForObject(
                "select status from carts where id = ?", String.class, cartId)).isEqualTo("ACTIVE");
        assertThat(jdbcTemplate.queryForObject(
                "select converted_order_id from carts where id = ?", Long.class, cartId)).isNull();
    }

    private String mergeBody(String itemsJson) {
        return "{\"items\": [" + itemsJson + "]}";
    }

    @Test
    void mergeAddsToExistingCartAndSumsDuplicateLinesInTheRequest() throws Exception {
        UserPrincipal principal = UserPrincipal.create(customerA);
        cartService.addItem(item(2), principal);

        mockMvc.perform(post("/api/cart/merge")
                        .with(user(principal))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mergeBody(
                                "{\"variantId\": " + variant.getId() + ", \"quantity\": 3},"
                                        + "{\"variantId\": " + variant.getId() + ", \"quantity\": 1}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.itemCount").value(1))
                .andExpect(jsonPath("$.data.items[0].quantity").value(6))
                .andExpect(jsonPath("$.data.items[0].variantId").value(variant.getId()));

        assertThat(cartItemRepositoryQuantity(customerA)).isEqualTo(6);
    }

    @Test
    void mergeIsAtomicWhenOneLineIsUnknown() throws Exception {
        UserPrincipal principal = UserPrincipal.create(customerB);
        cartService.addItem(item(2), principal);

        mockMvc.perform(post("/api/cart/merge")
                        .with(user(principal))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mergeBody(
                                "{\"variantId\": " + variant.getId() + ", \"quantity\": 1},"
                                        + "{\"variantId\": 999999999, \"quantity\": 1}")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("VARIANT_NOT_FOUND"));

        assertThat(cartItemRepositoryQuantity(customerB))
                .as("the valid first line must roll back with the failed one")
                .isEqualTo(2);
    }

    @Test
    void mergeRejectsQuantityBeyondAvailableStock() throws Exception {
        UserPrincipal principal = UserPrincipal.create(customerA);
        cartService.addItem(item(5), principal);
        jdbcTemplate.update("update product_variants set reserved_quantity = 3 where id = ?", variant.getId());

        mockMvc.perform(post("/api/cart/merge")
                        .with(user(principal))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mergeBody("{\"variantId\": " + variant.getId() + ", \"quantity\": 3}")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_STOCK"))
                .andExpect(jsonPath("$.details.availableQuantity").value(7));

        assertThat(cartItemRepositoryQuantity(customerA)).isEqualTo(5);
    }

    @Test
    void mergeValidatesTheRequestBody() throws Exception {
        UserPrincipal principal = UserPrincipal.create(customerA);

        mockMvc.perform(post("/api/cart/merge")
                        .with(user(principal))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\": []}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        mockMvc.perform(post("/api/cart/merge")
                        .with(user(principal))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mergeBody("{\"variantId\": " + variant.getId() + ", \"quantity\": 0}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void mergeReactivatesAConvertedCart() throws Exception {
        UserPrincipal principal = UserPrincipal.create(customerB);
        cartService.getCart(principal);
        Long cartId = cartIdOf(customerB);
        jdbcTemplate.update("update carts set status = 'CONVERTED', converted_order_id = 77 where id = ?", cartId);

        mockMvc.perform(post("/api/cart/merge")
                        .with(user(principal))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mergeBody("{\"variantId\": " + variant.getId() + ", \"quantity\": 2}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].quantity").value(2));

        assertThat(jdbcTemplate.queryForObject(
                "select status from carts where id = ?", String.class, cartId)).isEqualTo("ACTIVE");
        assertThat(jdbcTemplate.queryForObject(
                "select converted_order_id from carts where id = ?", Long.class, cartId)).isNull();
    }

    @Test
    void anonymousMergeIsRejected() throws Exception {
        mockMvc.perform(post("/api/cart/merge")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mergeBody("{\"variantId\": " + variant.getId() + ", \"quantity\": 1}")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    private int cartItemRepositoryQuantity(User user) {
        return jdbcTemplate.queryForObject(
                "select quantity from cart_items where cart_id = (select id from carts where user_id = ?)",
                Integer.class, user.getId());
    }

    @SafeVarargs
    private List<Object> runConcurrently(Callable<?>... tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.length);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new java.util.ArrayList<>();
            for (Callable<?> task : tasks) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        return task.call();
                    } catch (Throwable t) {
                        return t;
                    }
                }));
            }
            start.countDown();
            List<Object> results = new java.util.ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private User customer(String tag) {
        return userRepository.save(User.builder()
                .username("cart-" + tag + "-" + suffix)
                .email("cart-" + tag + "-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("CUSTOMER")
                .enabled(true)
                .isActive(true)
                .build());
    }

    private Long cartIdOf(User user) {
        List<Long> ids = jdbcTemplate.queryForList(
                "select id from carts where user_id = ?", Long.class, user.getId());
        return ids.isEmpty() ? null : ids.get(0);
    }
}
