package com.nocteon.nocteon_api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import com.nocteon.nocteon_api.auth.repository.UserRepository;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * The dashboard order surface is staff-only, and the {@code userId} filter is
 * enforced in the query.
 *
 * <p>Before this test, {@code /api/dashboard/**} only required
 * {@code .authenticated()}, and the order endpoints were gated on
 * {@code order:read} — a permission CUSTOMER holds for {@code /api/orders/me}.
 * Any customer token therefore read the whole order book and any order by id
 * (BLA-008 / SEC-003). CUSTOMER also holds no {@code dashboard:read}, so the
 * dashboard gate now refuses it before the method-level check runs.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class DashboardOrderAuthorizationIntegrationTest {

    private static final SimpleGrantedAuthority DASHBOARD =
            new SimpleGrantedAuthority("dashboard:read");
    private static final SimpleGrantedAuthority ORDER_READ =
            new SimpleGrantedAuthority("order:read");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private UserRepository userRepository;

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
        Long addressA = insertAddress(customerAId, "Customer A " + suffix);
        Long addressB = insertAddress(customerBId, "Customer B " + suffix);
        orderAId = insertOrder(customerAId, addressA, "ORD-AUTHZ-A-" + suffix, "111.00");
        orderBId = insertOrder(customerBId, addressB, "ORD-AUTHZ-B-" + suffix, "222.00");
    }

    @AfterEach
    void tearDown() {
        deleteFixtures();
    }

    // ─── the dashboard gate ──────────────────────────────────────────────────

    @Test
    void aCustomerTokenCannotListDashboardOrders() throws Exception {
        mockMvc.perform(get("/api/dashboard/orders")
                        .param("page", "0")
                        .param("size", "5")
                        .with(user("customer-a").authorities(ORDER_READ)))
                .andExpect(status().isForbidden());
    }

    @Test
    void aCustomerTokenCannotReadAnotherCustomersOrderById() throws Exception {
        mockMvc.perform(get("/api/dashboard/orders/{id}", orderBId)
                        .with(user("customer-a").authorities(ORDER_READ)))
                .andExpect(status().isForbidden());

        // The sub-resources are under the same gate, not just the detail route.
        mockMvc.perform(get("/api/dashboard/orders/{id}/payment", orderBId)
                        .with(user("customer-a").authorities(ORDER_READ)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/dashboard/orders/{id}/notes", orderBId)
                        .with(user("customer-a").authorities(ORDER_READ)))
                .andExpect(status().isForbidden());
    }

    @Test
    void moderatorAndAdminKeepTheDashboardOrderSurface() throws Exception {
        mockMvc.perform(get("/api/dashboard/orders")
                        .param("page", "0")
                        .param("size", "5")
                        .with(user("moderator").authorities(DASHBOARD, ORDER_READ)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/dashboard/orders/{id}", orderBId)
                        .with(user("moderator").authorities(DASHBOARD, ORDER_READ)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/dashboard/orders")
                        .param("page", "0")
                        .param("size", "5")
                        .with(user("admin").authorities(DASHBOARD, ORDER_READ)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/dashboard/orders/{id}", orderBId)
                        .with(user("admin").authorities(DASHBOARD, ORDER_READ)))
                .andExpect(status().isOk());
    }

    /**
     * The invoice stays the documented exception: a customer may download its
     * OWN invoice, and the service still answers 404 for someone else's.
     */
    @Test
    void aCustomerCanStillDownloadTheirOwnInvoice() throws Exception {
        UserPrincipal customerA = principalOf(customerAId);

        mockMvc.perform(get("/api/dashboard/orders/{id}/invoice", orderAId)
                        .with(user(customerA)))
                .andExpect(status().isOk());
    }

    // ─── ownership vs the dashboard gate ─────────────────────────────────────

    @Test
    void customerOrderListStaysOwnershipScoped() throws Exception {
        mockMvc.perform(get("/api/orders/me")
                        .param("page", "0")
                        .param("size", "10")
                        .with(user(principalOf(customerAId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].id").value(orderAId))
                .andExpect(jsonPath("$.data.content[0].customer.id").value(customerAId));
    }

    // ─── fixtures ────────────────────────────────────────────────────────────

    private Long insertCustomer(String tag) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO public.users (username, email, password, enabled, provider, role)
                VALUES (?, ?, 'x', true, 'LOCAL', 'CUSTOMER')
                RETURNING id
                """, Long.class, "authz-" + tag, "authz-" + tag + "@example.test");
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
                """, Long.class, userId, addressId, orderNumber, new java.math.BigDecimal(total));
    }

    private UserPrincipal principalOf(Long userId) {
        return UserPrincipal.create(userRepository.findById(userId).orElseThrow());
    }

    private void deleteFixtures() {
        if (suffix == null) {
            return;
        }
        jdbcTemplate.update("""
                DELETE FROM public.orders WHERE order_number LIKE ?
                """, "ORD-AUTHZ-%-" + suffix);
        jdbcTemplate.update("""
                DELETE FROM public.addresses WHERE full_name LIKE ?
                """, "Customer % " + suffix);
        jdbcTemplate.update("""
                DELETE FROM public.users WHERE username LIKE ?
                """, "authz-%-" + suffix);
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
