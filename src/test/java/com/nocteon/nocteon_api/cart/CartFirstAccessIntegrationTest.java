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
import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.enums.Provider;
import com.nocteon.nocteon_api.auth.repository.UserRepository;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.category.entity.Category;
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
