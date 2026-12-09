package com.nocteon.nocteon_api.config;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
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
 * The OpenAPI document and Swagger UI publish the whole API model (paths,
 * schemas, tryItOut). They are a development tool, not a public surface.
 *
 * <p>Before SEC-101 both were permitAll, so an anonymous caller got the full
 * document and a working explorer. The prod profile disables springdoc, but any
 * non-prod deployment inherited the anonymous exposure; the filter chain now
 * requires the staff {@code audit:read} authority as well.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class OpenApiSecurityTest {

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
    void anonymousCallersCannotReadTheApiDocument() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void anonymousCallersCannotOpenSwaggerUi() throws Exception {
        mockMvc.perform(get("/swagger-ui/index.html"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aCustomerTokenCannotReadTheApiDocument() throws Exception {
        mockMvc.perform(get("/v3/api-docs")
                        .with(user("customer").authorities(ORDER_READ)))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/swagger-ui/index.html")
                        .with(user("customer").authorities(ORDER_READ)))
                .andExpect(status().isForbidden());
    }

    @Test
    void aStaffTokenWithAuditReadCanReadTheApiDocument() throws Exception {
        mockMvc.perform(get("/v3/api-docs")
                        .with(user("admin").authorities(AUDIT_READ)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").exists());
    }

    @Test
    void aStaffTokenWithAuditReadCanOpenSwaggerUi() throws Exception {
        mockMvc.perform(get("/swagger-ui/index.html")
                        .with(user("admin").authorities(AUDIT_READ)))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Swagger UI")));
    }

    @Test
    void anonymousCallersCannotReadTheYamlDocument() throws Exception {
        mockMvc.perform(get("/v3/api-docs.yaml"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aCustomerTokenCannotReadTheYamlDocument() throws Exception {
        mockMvc.perform(get("/v3/api-docs.yaml")
                        .with(user("customer").authorities(ORDER_READ)))
                .andExpect(status().isForbidden());
    }

    @Test
    void aStaffTokenWithAuditReadCanReadTheYamlDocument() throws Exception {
        mockMvc.perform(get("/v3/api-docs.yaml")
                        .with(user("admin").authorities(AUDIT_READ)))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("openapi:")));
    }
}
