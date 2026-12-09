package com.nocteon.nocteon_api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * SEC-010: the deployment had only Spring Security's default headers.
 *
 * <p>The JSON API and Swagger UI now run on separate filter chains. The API
 * chain answers {@code default-src 'none'} and forbids inline script; the
 * Swagger chain keeps {@code 'unsafe-inline'} because its bootstrap script is
 * inline. Each header is emitted once: a duplicated policy is a proxy bug and
 * two policies are enforced as their intersection, which is not what anyone
 * intended.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class SecurityHeadersTest {

    private static final SimpleGrantedAuthority AUDIT_READ =
            new SimpleGrantedAuthority("audit:read");

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Test
    void apiResponsesCarryTheHardeningHeaders() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/settings"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy",
                        allOf(containsString("default-src 'none'"),
                                containsString("frame-ancestors 'none'"),
                                containsString("object-src 'none'"),
                                containsString("upgrade-insecure-requests"))))
                .andExpect(header().string("Referrer-Policy",
                        "strict-origin-when-cross-origin"))
                .andExpect(header().string("Permissions-Policy",
                        allOf(containsString("camera=()"),
                                containsString("geolocation=()"),
                                containsString("microphone=()"))))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andReturn();

        assertThat(result.getResponse().getHeaders("Content-Security-Policy"))
                .as("a proxy must not end up with two policies")
                .hasSize(1);
        assertThat(result.getResponse().getHeader("Content-Security-Policy"))
                .as("the JSON API must not allow inline script")
                .doesNotContain("unsafe-inline");
    }

    @Test
    void hstsIsPresentOnSecureRequests() throws Exception {
        mockMvc.perform(get("/api/settings").secure(true))
                .andExpect(status().isOk())
                .andExpect(header().string("Strict-Transport-Security",
                        allOf(containsString("max-age=31536000"),
                                containsString("includeSubDomains"))));
    }

    @Test
    void theSwaggerChainKeepsTheInlinePolicyItNeeds() throws Exception {
        mockMvc.perform(get("/v3/api-docs")
                        .with(user("admin").authorities(AUDIT_READ)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy",
                        allOf(containsString("script-src 'self' 'unsafe-inline'"),
                                containsString("style-src 'self' 'unsafe-inline'"),
                                containsString("upgrade-insecure-requests"))));
    }
}
