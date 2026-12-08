package com.nocteon.nocteon_api.actuator;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * Render probes {@code /actuator/health}; the security chain must leave the health
 * and info endpoints public while keeping the operational endpoint family on a
 * staff authority.
 *
 * <p>Before SEC-008 the non-public actuator endpoints fell through to
 * {@code anyRequest().authenticated()}, so a CUSTOMER token read the whole metric
 * inventory. The CUSTOMER-side check below reproduces that with an authority the
 * least-privileged role actually holds ({@code order:read}).
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class ActuatorHealthSecurityTest {

    private static final SimpleGrantedAuthority AUDIT_READ =
            new SimpleGrantedAuthority("audit:read");
    private static final SimpleGrantedAuthority ORDER_READ =
            new SimpleGrantedAuthority("order:read");

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Test
    void healthIsPublic() throws Exception {
        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void infoIsPublic() throws Exception {
        mockMvc.perform(get("/actuator/info"))
                .andExpect(status().isOk());
    }

    @Test
    void metricsStillRequireAuthentication() throws Exception {
        mockMvc.perform(get("/actuator/metrics"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aCustomerTokenCannotReadMetrics() throws Exception {
        mockMvc.perform(get("/actuator/metrics")
                        .with(user("customer").authorities(ORDER_READ)))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/actuator/metrics/jvm.memory.used")
                        .with(user("customer").authorities(ORDER_READ)))
                .andExpect(status().isForbidden());
    }

    @Test
    void aStaffTokenWithAuditReadCanReadMetrics() throws Exception {
        mockMvc.perform(get("/actuator/metrics")
                        .with(user("admin").authorities(AUDIT_READ)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.names").isArray());
    }
}
