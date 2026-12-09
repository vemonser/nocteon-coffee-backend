package com.nocteon.nocteon_api.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * BR-033: the dashboard orders query honours {@code userId} server-side.
 *
 * <p>{@code OrderFilterRequest} bound the parameter, but
 * {@code OrderQueryService.getAllOrders} never passed it to the repository, so
 * {@code ?userId=X}, an empty value and no value all returned the whole order
 * book (QA-031 / BLA-025). Two customers with one order each make an ignored
 * filter impossible to miss; a bogus id must return an empty page rather than
 * falling back to "no filter".
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class OrderDashboardUserFilterIntegrationTest {

    private static final SimpleGrantedAuthority DASHBOARD =
            new SimpleGrantedAuthority("dashboard:read");
    private static final SimpleGrantedAuthority ORDER_READ =
            new SimpleGrantedAuthority("order:read");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    private String suffix;
    private Long customerAId;
    private Long customerBId;
    private Long orderAId;
    private Long orderBId;

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        deleteFixtures();

        customerAId = insertCustomer("a-" + suffix);
        customerBId = insertCustomer("b-" + suffix);
        Long addressA = insertAddress(customerAId, "Filter A " + suffix);
        Long addressB = insertAddress(customerBId, "Filter B " + suffix);
        orderAId = insertOrder(customerAId, addressA, "ORD-FILTER-A-" + suffix, "111.00");
        orderBId = insertOrder(customerBId, addressB, "ORD-FILTER-B-" + suffix, "222.00");
    }

    @AfterEach
    void tearDown() {
        deleteFixtures();
    }

    @Test
    void userIdFilterReturnsOnlyThatCustomersOrders() throws Exception {
        mockMvc.perform(get("/api/dashboard/orders")
                        .param("page", "0")
                        .param("size", "10")
                        .param("userId", String.valueOf(customerAId))
                        .with(user("admin").authorities(DASHBOARD, ORDER_READ)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].id").value(orderAId))
                .andExpect(jsonPath("$.data.content[0].customer.id").value(customerAId));

        mockMvc.perform(get("/api/dashboard/orders")
                        .param("page", "0")
                        .param("size", "10")
                        .param("userId", String.valueOf(customerBId))
                        .with(user("admin").authorities(DASHBOARD, ORDER_READ)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].id").value(orderBId))
                .andExpect(jsonPath("$.data.content[0].customer.id").value(customerBId));
    }

    @Test
    void anUnknownUserIdReturnsAnEmptyPage() throws Exception {
        mockMvc.perform(get("/api/dashboard/orders")
                        .param("page", "0")
                        .param("size", "10")
                        .param("userId", "999999999")
                        .with(user("admin").authorities(DASHBOARD, ORDER_READ)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0))
                .andExpect(jsonPath("$.data.content.length()").value(0));
    }

    /** The cards behind the list read the same filter, so they cannot disagree. */
    @Test
    void userIdFilterAlsoDrivesTheStatsCards() throws Exception {
        mockMvc.perform(get("/api/dashboard/orders/stats")
                        .param("userId", String.valueOf(customerAId))
                        .with(user("admin").authorities(DASHBOARD, ORDER_READ)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
    }

    /**
     * An empty value is "no filter", not a bogus id: the query must behave like
     * the parameter was absent, never like it silently matched nothing or
     * everything because the binder turned it into null twice.
     */
    @Test
    void anEmptyUserIdIsTreatedAsNoFilter() throws Exception {
        // The database is seeded, so "the whole book" is not the fixture count.
        // Compare against the same query with no parameter: an empty value must
        // behave exactly like an absent one, not like a filter on null.
        String withoutParam = mockMvc.perform(get("/api/dashboard/orders")
                        .param("page", "0")
                        .param("size", "10")
                        .with(user("admin").authorities(DASHBOARD, ORDER_READ)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        int totalWithoutParam = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(withoutParam)
                .path("data")
                .path("totalElements")
                .asInt();

        mockMvc.perform(get("/api/dashboard/orders")
                        .param("page", "0")
                        .param("size", "10")
                        .param("userId", "")
                        .with(user("admin").authorities(DASHBOARD, ORDER_READ)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(totalWithoutParam));
    }

    /** A non-numeric id is a client error, not the whole book and not an empty page. */
    @Test
    void aNonNumericUserIdIsA400() throws Exception {
        mockMvc.perform(get("/api/dashboard/orders")
                        .param("page", "0")
                        .param("size", "10")
                        .param("userId", "not-a-number")
                        .with(user("admin").authorities(DASHBOARD, ORDER_READ)))
                .andExpect(status().isBadRequest());
    }

    // ─── fixtures ────────────────────────────────────────────────────────────

    private Long insertCustomer(String tag) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO public.users (username, email, password, enabled, provider, role)
                VALUES (?, ?, 'x', true, 'LOCAL', 'CUSTOMER')
                RETURNING id
                """, Long.class, "filter-" + tag, "filter-" + tag + "@example.test");
    }

    private Long insertAddress(Long userId, String fullName) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO public.addresses (user_id, full_name, phone, street, city, country)
                VALUES (?, ?, '01000000000', ?, 'Cairo', 'Egypt')
                RETURNING id
                """, Long.class, userId, fullName, "Street " + fullName);
    }

    private Long insertOrder(Long userId, Long addressId, String orderNumber, String total) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO public.orders
                    (user_id, address_id, order_number, status, payment_status, payment_method,
                     shipping_cost, total_amount)
                VALUES (?, ?, ?, 'CONFIRMED', 'PAID', 'CASH_ON_DELIVERY', 0, ?)
                RETURNING id
                """, Long.class, userId, addressId, orderNumber, new BigDecimal(total));
    }

    private void deleteFixtures() {
        if (suffix == null) {
            return;
        }
        jdbcTemplate.update("DELETE FROM public.orders WHERE order_number LIKE ?", "ORD-FILTER-%-" + suffix);
        jdbcTemplate.update("DELETE FROM public.addresses WHERE full_name LIKE ?", "Filter % " + suffix);
        jdbcTemplate.update("DELETE FROM public.users WHERE username LIKE ?", "filter-%-" + suffix);
    }

    /** Guards the fixture, not the product: both test customers must have one order. */
    @Test
    void fixturesAreInPlace() {
        long a = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM public.orders WHERE user_id = ?", Long.class, customerAId);
        long b = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM public.orders WHERE user_id = ?", Long.class, customerBId);
        assertThat(a).isEqualTo(1);
        assertThat(b).isEqualTo(1);
    }
}
