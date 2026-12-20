package com.nocteon.nocteon_api.auth;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * The dashboard gate applies to the SURFACE, not to the order controller.
 *
 * <p>{@code order:read} is held by CUSTOMER for {@code /api/orders/me}. Before
 * the gate, that one authority opened the whole admin order API. This test
 * walks the dashboard prefixes with a token that has {@code order:read} and
 * nothing else: every one must be 403. A new controller that maps under
 * {@code /api/dashboard} inherits the gate automatically; this is the proof.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class DashboardSurfaceGateTest {

    private static final SimpleGrantedAuthority ORDER_READ =
            new SimpleGrantedAuthority("order:read");

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/dashboard",
            "/api/dashboard/overview",
            "/api/dashboard/orders",
            "/api/dashboard/orders/stats",
            "/api/dashboard/nav-counts",
            "/api/dashboard/notifications",
            "/api/dashboard/carts",
            "/api/dashboard/audit-logs",
            "/api/dashboard/roles",
            "/api/dashboard/permissions",
            "/api/dashboard/users",
            "/api/dashboard/product-options",
            "/api/dashboard/shipping-zones",
            "/api/dashboard/ai/status",
            "/api/dashboard/settings",
            "/api/dashboard/policies"
    })
    void aStaffTokenWithoutTheDashboardGateIsRefused(String path) throws Exception {
        mockMvc.perform(get(path).with(user("staff").authorities(ORDER_READ)))
                .andExpect(status().isForbidden());
    }

    /** The invoice route is the documented exception and must stay reachable. */
    @Test
    void theInvoiceRouteIsNotBlanketRefusedByTheGate() throws Exception {
        mockMvc.perform(get("/api/dashboard/orders/{id}/invoice", 1L)
                        .with(user("customer").authorities(ORDER_READ)))
                .andExpect(status().isNotFound());
    }
}
