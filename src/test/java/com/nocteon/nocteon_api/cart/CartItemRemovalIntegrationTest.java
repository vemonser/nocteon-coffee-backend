package com.nocteon.nocteon_api.cart;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
 * QA-001 / QA-002: every cart removal path must delete the row.
 *
 * <p>Before the fix the service deleted through the repository while
 * {@code cart.items} still held the child. The cascade merge re-inserted the
 * row (DELETE answered 200 but the row stayed) or threw
 * {@code ObjectDeletedException} (checkout answered 500). The checkout path was
 * covered; the two operator-visible removal paths were not. This class pins
 * them both, plus a two-line removal so a bug that clears the whole cart cannot
 * pass as "the line went away".
 *
 * <p>Not {@code @Transactional}: each request commits and the assertions read
 * the committed rows.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class CartItemRemovalIntegrationTest {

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
    private User customer;
    private Category category;
    private Product product;
    private ProductVariant first;
    private ProductVariant second;

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8);

        category = categoryRepository.save(
                Category.builder().slug("cart-rm-cat-" + suffix).isActive(true).build());
        product = productRepository.save(Product.builder()
                .slug("cart-rm-product-" + suffix)
                .category(category)
                .productType(ProductType.COFFEE)
                .isActive(true)
                .build());
        first = variant("one");
        second = variant("two");

        customer = userRepository.save(User.builder()
                .username("cart-rm-" + suffix)
                .email("cart-rm-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("CUSTOMER")
                .enabled(true)
                .isActive(true)
                .build());
    }

    @AfterEach
    void cleanUp() {
        if (customer != null && customer.getId() != null) {
            jdbcTemplate.update(
                    "delete from cart_items where cart_id in (select id from carts where user_id = ?)",
                    customer.getId());
            jdbcTemplate.update("delete from carts where user_id = ?", customer.getId());
            jdbcTemplate.update("delete from users where id = ?", customer.getId());
        }
        for (ProductVariant variant : List.of(first, second)) {
            if (variant != null) {
                jdbcTemplate.update("delete from inventory_movements where variant_id = ?", variant.getId());
                jdbcTemplate.update("delete from product_variants where id = ?", variant.getId());
            }
        }
        if (product != null) {
            jdbcTemplate.update("delete from products where id = ?", product.getId());
        }
        if (category != null) {
            jdbcTemplate.update("delete from categories where id = ?", category.getId());
        }
    }

    @Test
    void settingQuantityToZeroRemovesTheLine() throws Exception {
        add(first);
        Long itemId = onlyItemId();

        mockMvc.perform(put("/api/cart/items/{id}", itemId)
                        .param("quantity", "0")
                        .with(user(UserPrincipal.create(customer))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(0))
                .andExpect(jsonPath("$.data.itemCount").value(0));

        assertThat(itemCount()).as("the cart_items row is gone, not re-inserted").isZero();
    }

    @Test
    void deletingTheLineRemovesIt() throws Exception {
        add(first);
        Long itemId = onlyItemId();

        mockMvc.perform(delete("/api/cart/items/{id}", itemId)
                        .with(user(UserPrincipal.create(customer))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(0))
                .andExpect(jsonPath("$.data.itemCount").value(0));

        assertThat(itemCount()).isZero();
    }

    @Test
    void deletingOneLineLeavesTheOther() throws Exception {
        add(first);
        add(second);
        assertThat(itemCount()).isEqualTo(2);

        Long firstItemId = jdbcTemplate.queryForObject(
                "select id from cart_items where cart_id = (select id from carts where user_id = ?) "
                        + "and product_variant_id = ?",
                Long.class, customer.getId(), first.getId());

        mockMvc.perform(delete("/api/cart/items/{id}", firstItemId)
                        .with(user(UserPrincipal.create(customer))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1));

        assertThat(itemCount()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from cart_items where cart_id = (select id from carts where user_id = ?) "
                        + "and product_variant_id = ?",
                Integer.class, customer.getId(), second.getId()))
                .isEqualTo(1);
    }

    private ProductVariant variant(String tag) {
        return variantRepository.save(ProductVariant.builder()
                .product(product)
                .sku("cart-rm-sku-" + tag + "-" + suffix)
                .price(new BigDecimal("120.00"))
                .stockQuantity(10)
                .reorderThreshold(1)
                .isActive(true)
                .build());
    }

    private void add(ProductVariant variant) throws Exception {
        mockMvc.perform(post("/api/cart/items")
                        .with(user(UserPrincipal.create(customer)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variantId\": " + variant.getId() + ", \"quantity\": 1}"))
                .andExpect(status().isCreated());
    }

    private int itemCount() {
        Integer count = jdbcTemplate.queryForObject(
                "select count(*) from cart_items where cart_id in "
                        + "(select id from carts where user_id = ?)",
                Integer.class, customer.getId());
        return count == null ? 0 : count;
    }

    private Long onlyItemId() {
        List<Long> ids = jdbcTemplate.queryForList(
                "select id from cart_items where cart_id in "
                        + "(select id from carts where user_id = ?)",
                Long.class, customer.getId());
        assertThat(ids).as("the fixture has exactly one cart line").hasSize(1);
        return ids.get(0);
    }
}
