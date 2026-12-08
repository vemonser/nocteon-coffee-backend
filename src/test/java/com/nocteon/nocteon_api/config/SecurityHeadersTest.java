package com.nocteon.nocteon_api.config;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * SEC-010: API responses used to carry only the Spring Security defaults
 * (X-Content-Type-Options, X-Frame-Options) and no HSTS, CSP, Referrer-Policy or
 * Permissions-Policy. The deployment had nowhere to inherit them from.
 *
 * <p>HSTS is intentionally emitted only on requests the container marks secure;
 * the test drives a secure MockMvc request to observe it, matching the Render
 * proxy path ({@code server.forward-headers-strategy=native}).
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class SecurityHeadersTest {

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Test
    void apiResponsesCarryTheHardeningHeaders() throws Exception {
        mockMvc.perform(get("/api/settings"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy",
                        allOf(containsString("default-src 'self'"),
                                containsString("frame-ancestors 'none'"),
                                containsString("object-src 'none'"))))
                .andExpect(header().string("Referrer-Policy",
                        "strict-origin-when-cross-origin"))
                .andExpect(header().string("Permissions-Policy",
                        allOf(containsString("camera=()"),
                                containsString("geolocation=()"),
                                containsString("microphone=()"))))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"));
    }

    @Test
    void hstsIsPresentOnSecureRequests() throws Exception {
        mockMvc.perform(get("/api/settings").secure(true))
                .andExpect(status().isOk())
                .andExpect(header().string("Strict-Transport-Security",
                        allOf(containsString("max-age=31536000"),
                                containsString("includeSubDomains"))));
    }
}
