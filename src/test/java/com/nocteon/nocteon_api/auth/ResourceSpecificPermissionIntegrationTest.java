package com.nocteon.nocteon_api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * BR-029: zone and option actions are authorized by their own resource slugs.
 *
 * <p>Before this test the Permission enum knew only {@code shipping:*} and
 * {@code product:*}, so a role could not be granted {@code shipping_zone:*}
 * (PUT answered 422 unknown permission) while a parent-only role could manage
 * zones and read product options (QA-029 / SEC-005 / BLA-020).
 *
 * <p>The simulated principals mirror the two roles the audit used: one holding
 * only the resource-specific grant, one holding only the parent grant. The
 * parent holder also carries {@code dashboard:read}; without it the dashboard
 * gate would answer 403 for the wrong reason and the test would not prove the
 * resource split.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class ResourceSpecificPermissionIntegrationTest {

    private static final SimpleGrantedAuthority DASHBOARD =
            new SimpleGrantedAuthority("dashboard:read");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    private String suffix;
    private String roleName;

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        roleName = "AUDITW1_" + suffix.toUpperCase();
        deleteFixtures();
    }

    @AfterEach
    void tearDown() {
        deleteFixtures();
    }

    // ─── the slugs are grantable ─────────────────────────────────────────────

    @Test
    void aCustomRoleCanBeGrantedTheResourceSpecificSlugs() throws Exception {
        mockMvc.perform(post("/api/dashboard/roles")
                        .with(user("admin").authorities(
                                new SimpleGrantedAuthority("role:manage"), DASHBOARD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"%s","description":"audit w1","cloneFrom":"CUSTOMER"}
                                """.formatted(roleName)))
                .andExpect(status().isCreated());

        mockMvc.perform(put("/api/dashboard/roles/{name}", roleName)
                        .with(user("admin").authorities(
                                new SimpleGrantedAuthority("role:manage"), DASHBOARD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"permissions":[
                                  "shipping_zone:read","shipping_zone:create",
                                  "product_option:read","product_option:create"]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.granted[?(@=='shipping_zone:read')]").exists())
                .andExpect(jsonPath("$.data.granted[?(@=='shipping_zone:create')]").exists())
                .andExpect(jsonPath("$.data.granted[?(@=='product_option:read')]").exists())
                .andExpect(jsonPath("$.data.granted[?(@=='product_option:create')]").exists());
    }

    // ─── shipping zones ──────────────────────────────────────────────────────

    @Test
    void readingZonesNeedsShippingZoneReadNotTheParentShippingRead() throws Exception {
        mockMvc.perform(get("/api/dashboard/shipping-zones")
                        .with(user("parent-only").authorities(
                                DASHBOARD, new SimpleGrantedAuthority("shipping:read"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/dashboard/shipping-zones")
                        .with(user("zone-reader").authorities(
                                DASHBOARD, new SimpleGrantedAuthority("shipping_zone:read"))))
                .andExpect(status().isOk());
    }

    @Test
    void creatingAZoneNeedsShippingZoneCreateNotTheParentShippingCreate() throws Exception {
        String body = """
                {"name":"W1 Zone %s","cities":["W1 City %s"],"shippingCost":33,"active":true}
                """.formatted(suffix, suffix);

        mockMvc.perform(post("/api/dashboard/shipping-zones")
                        .with(user("parent-only").authorities(
                                DASHBOARD, new SimpleGrantedAuthority("shipping:create")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/dashboard/shipping-zones")
                        .with(user("zone-writer").authorities(
                                DASHBOARD, new SimpleGrantedAuthority("shipping_zone:create")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.name").value("W1 Zone " + suffix));
    }

    // ─── product options ─────────────────────────────────────────────────────

    @Test
    void readingOptionsNeedsProductOptionReadNotTheParentProductRead() throws Exception {
        mockMvc.perform(get("/api/dashboard/product-options")
                        .with(user("parent-only").authorities(
                                DASHBOARD, new SimpleGrantedAuthority("product:read"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/dashboard/product-options")
                        .with(user("option-reader").authorities(
                                DASHBOARD, new SimpleGrantedAuthority("product_option:read"))))
                .andExpect(status().isOk());
    }

    /**
     * A write action proves the split without depending on request-body binding:
     * DELETE reaches method security before any body is read. The right authority
     * gets the domain's 404 (the id does not exist); the parent grant is refused.
     *
     * <p>{@code product_option:create} itself is covered by
     * {@link #aCustomRoleCanBeGrantedTheResourceSpecificSlugs()} and by the
     * structural authority check in {@code AuthorizationConfigTest}; the POST
     * routes for options do not currently bind a body (the controller imports
     * Swagger's {@code @RequestBody}), so an HTTP create cannot reach method
     * security and is outside this workstream.
     */
    @Test
    void deletingAnOptionNeedsProductOptionDeleteNotTheParentProductUpdate() throws Exception {
        mockMvc.perform(delete("/api/dashboard/product-options/999999")
                        .with(user("parent-only").authorities(
                                DASHBOARD, new SimpleGrantedAuthority("product:update"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/dashboard/product-options/999999")
                        .with(user("option-writer").authorities(
                                DASHBOARD, new SimpleGrantedAuthority("product_option:delete"))))
                .andExpect(status().isNotFound());
    }

    // ─── fixtures ────────────────────────────────────────────────────────────

    private void deleteFixtures() {
        if (suffix == null) {
            return;
        }
        jdbcTemplate.update("DELETE FROM public.role_permissions WHERE role_name = ?", roleName);
        jdbcTemplate.update("DELETE FROM public.roles WHERE name = ?", roleName);

        jdbcTemplate.update("""
                DELETE FROM shipping_zone_cities WHERE shipping_zone_id IN
                (SELECT id FROM shipping_zones WHERE name LIKE ?)
                """, "W1 Zone " + suffix);
        jdbcTemplate.update("DELETE FROM shipping_zones WHERE name LIKE ?", "W1 Zone " + suffix);

        String slugPattern = "w1-option-" + suffix.toLowerCase() + "%";
        jdbcTemplate.update("DELETE FROM product_option_translations WHERE option_id IN "
                + "(SELECT id FROM product_options WHERE slug LIKE ?)", slugPattern);
        jdbcTemplate.update("DELETE FROM product_option_values WHERE option_id IN "
                + "(SELECT id FROM product_options WHERE slug LIKE ?)", slugPattern);
        jdbcTemplate.update("DELETE FROM product_option_links WHERE option_id IN "
                + "(SELECT id FROM product_options WHERE slug LIKE ?)", slugPattern);
        jdbcTemplate.update("DELETE FROM product_options WHERE slug LIKE ?", slugPattern);
        jdbcTemplate.update(
                "DELETE FROM audit_logs WHERE entity_slug LIKE ?", slugPattern);
    }

    /**
     * The owner decision of 2026-12-07: MODERATOR does not manage shipping zones
     * or product options. The dashboard must not show those buttons to a
     * moderator, or they answer 403. This pins the data the UI reads.
     */
    @Test
    void moderatorDoesNotHoldZoneOrOptionManagementButAdminDoes() {
        assertThat(jdbcTemplate.queryForList(
                "select permission from public.role_permissions where role_name = 'MODERATOR' "
                        + "and (permission like 'shipping_zone:%' or permission like 'product_option:%')",
                String.class))
                .as("MODERATOR must not manage zones or options")
                .isEmpty();

        assertThat(jdbcTemplate.queryForList(
                "select permission from public.role_permissions where role_name = 'ADMIN' "
                        + "and permission like 'shipping_zone:%'",
                String.class))
                .hasSize(4);

        assertThat(jdbcTemplate.queryForList(
                "select permission from public.role_permissions where role_name = 'ADMIN' "
                        + "and permission like 'product_option:%'",
                String.class))
                .hasSize(4);
    }
}
