package com.nocteon.nocteon_api.storePolicy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.enums.Provider;
import com.nocteon.nocteon_api.auth.repository.UserRepository;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.common.dto.LookupFilterRequest;
import com.nocteon.nocteon_api.common.util.SlugUtils;
import com.nocteon.nocteon_api.storePolicy.service.StorePolicyService;
import com.nocteon.nocteon_api.support.TestJwtKeys;

@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class StorePolicyCrudIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserRepository userRepository;
    @Autowired private StorePolicyService storePolicyService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private String suffix;
    private User admin;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        cleanup();
        admin = userRepository.save(User.builder()
                .username("policy-admin-" + suffix)
                .email("policy-admin-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("ADMIN")
                .enabled(true)
                .isActive(true)
                .build());
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    private void cleanup() {
        if (suffix == null) {
            return;
        }
        String pattern = "%" + suffix + "%";
        jdbcTemplate.update("DELETE FROM store_policy_translations WHERE policy_id IN "
                + "(SELECT id FROM store_policies WHERE slug LIKE ?)", pattern);
        jdbcTemplate.update("DELETE FROM store_policies WHERE slug LIKE ?", pattern);
        jdbcTemplate.update("DELETE FROM audit_logs WHERE entity_type = 'StorePolicy' AND entity_slug LIKE ?", pattern);
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE ?", pattern);
    }

    private String body(String enTitle, String enContent, String arTitle, String arContent, boolean published) {
        return """
                {
                  "published": %s,
                  "translations": [
                    {"language": "en", "title": "%s", "content": "%s"},
                    {"language": "ar", "title": "%s", "content": "%s"}
                  ]
                }
                """.formatted(published, enTitle, enContent, arTitle, arContent);
    }

    private String createPolicy(String enTitle, String enContent, boolean published) throws Exception {
        MvcResult created = mockMvc.perform(post("/api/dashboard/policies")
                        .with(user(UserPrincipal.create(admin)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(enTitle, enContent, "سياسة " + suffix, "محتوى " + suffix, published)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(created.getResponse().getContentAsString()).path("data").path("slug").asText();
    }

    @Test
    void adminCreatesPublishedBilingualPolicyWithSlugAndVersionOne() throws Exception {
        String title = "Policy Audit " + suffix;

        MvcResult created = mockMvc.perform(post("/api/dashboard/policies")
                        .with(user(UserPrincipal.create(admin)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(title, "Policy content " + suffix, "سياسة " + suffix, "محتوى " + suffix, true)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.slug").value(SlugUtils.toSlug(title)))
                .andExpect(jsonPath("$.data.published").value(true))
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.translations.length()").value(2))
                .andReturn();

        String slug = objectMapper.readTree(created.getResponse().getContentAsString())
                .path("data").path("slug").asText();
        Integer audits = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM audit_logs
                WHERE action = 'STORE_POLICY_CREATE' AND entity_type = 'StorePolicy'
                  AND entity_slug = ? AND user_email = ?
                """, Integer.class, slug, admin.getEmail());
        assertThat(audits).isEqualTo(1);
        String newValues = jdbcTemplate.queryForObject("""
                SELECT new_values FROM audit_logs
                WHERE action = 'STORE_POLICY_CREATE' AND entity_slug = ?
                """, String.class, slug);
        assertThat(newValues).contains(title).contains("true").contains("1");
    }

    @Test
    void updateIncrementsVersionAndRecordsAuditDiff() throws Exception {
        String title = "Policy Update " + suffix;
        String slug = createPolicy(title, "Original content", false);

        String renamed = "Policy Update Renamed " + suffix;
        mockMvc.perform(put("/api/dashboard/policies/{slug}", slug)
                        .with(user(UserPrincipal.create(admin)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(renamed, "Updated content", "سياسة " + suffix, "محتوى " + suffix, true)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.slug").value(slug))
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.published").value(true))
                .andExpect(jsonPath("$.data.translations[0].title").value(renamed));

        Integer audits = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'STORE_POLICY_UPDATE' AND entity_slug = ?",
                Integer.class, slug);
        assertThat(audits).isEqualTo(1);
        String oldValues = jdbcTemplate.queryForObject(
                "SELECT old_values FROM audit_logs WHERE action = 'STORE_POLICY_UPDATE' AND entity_slug = ?",
                String.class, slug);
        String newValues = jdbcTemplate.queryForObject(
                "SELECT new_values FROM audit_logs WHERE action = 'STORE_POLICY_UPDATE' AND entity_slug = ?",
                String.class, slug);
        assertThat(oldValues).contains(title).contains("1");
        assertThat(newValues).contains(renamed).contains("2");
    }

    @Test
    void rejectsMissingArabicTranslationAndBlankContent() throws Exception {
        String onlyEnglish = """
                {
                  "published": true,
                  "translations": [
                    {"language": "en", "title": "Only English %s", "content": "Content"}
                  ]
                }
                """.formatted(suffix);
        mockMvc.perform(post("/api/dashboard/policies")
                        .with(user(UserPrincipal.create(admin)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(onlyEnglish))
                .andExpect(status().isBadRequest());

        String blankContent = """
                {
                  "published": true,
                  "translations": [
                    {"language": "en", "title": "Blank %s", "content": "   "},
                    {"language": "ar", "title": "فارغ %s", "content": "محتوى"}
                  ]
                }
                """.formatted(suffix, suffix);
        mockMvc.perform(post("/api/dashboard/policies")
                        .with(user(UserPrincipal.create(admin)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(blankContent))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsHtmlContent() throws Exception {
        mockMvc.perform(post("/api/dashboard/policies")
                        .with(user(UserPrincipal.create(admin)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("Html Policy " + suffix, "<script>alert(1)</script>",
                                "سياسة " + suffix, "محتوى", true)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void dashboardGateAndPolicyPermissionsAreEnforced() throws Exception {
        mockMvc.perform(get("/api/dashboard/policies")
                        .with(user("staff").authorities(new SimpleGrantedAuthority("dashboard:read"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/dashboard/policies")
                        .with(user("reader").authorities(
                                new SimpleGrantedAuthority("dashboard:read"),
                                new SimpleGrantedAuthority("policy:read"))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/dashboard/policies")
                        .with(user("creator").authorities(
                                new SimpleGrantedAuthority("dashboard:read"),
                                new SimpleGrantedAuthority("policy:create")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("Creator Policy " + suffix, "Content",
                                "سياسة " + suffix, "محتوى", true)))
                .andExpect(status().isCreated());
    }

    @Test
    void rejectsNullTranslationElementAndOversizedContent() throws Exception {
        String nullElement = """
                {
                  "published": true,
                  "translations": [
                    {"language": "en", "title": "Null element %s", "content": "ok"},
                    null,
                    {"language": "ar", "title": "عنصر فارغ %s", "content": "محتوى"}
                  ]
                }
                """.formatted(suffix, suffix);
        mockMvc.perform(post("/api/dashboard/policies")
                        .with(user(UserPrincipal.create(admin)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(nullElement))
                .andExpect(status().isBadRequest());

        String huge = "a".repeat(20001);
        mockMvc.perform(post("/api/dashboard/policies")
                        .with(user(UserPrincipal.create(admin)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("Oversized " + suffix, huge, "كبير " + suffix, "محتوى", true)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void restoreIsAuditedAndBumpsVersion() throws Exception {
        String slug = createPolicy("Restore Audit " + suffix, "Restore content", true);
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM store_policies WHERE slug = ?", Long.class, slug);

        mockMvc.perform(delete("/api/dashboard/policies/{slug}", slug)
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isNoContent());
        mockMvc.perform(patch("/api/dashboard/policies/{id}/restore", id)
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/dashboard/policies/{slug}", slug)
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.published").value(true));

        Integer audits = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM audit_logs
                WHERE action = 'ENTITY_RESTORE' AND entity_type = 'StorePolicy' AND entity_slug = ?
                """, Integer.class, slug);
        assertThat(audits).isEqualTo(1);
    }

    @Test
    void softDeleteRestoreAndPermanentDeleteFollowTrashRules() throws Exception {
        String title = "Trash Policy " + suffix;
        String slug = createPolicy(title, "Trash content", false);
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM store_policies WHERE slug = ?", Long.class, slug);

        mockMvc.perform(delete("/api/dashboard/policies/{slug}", slug)
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/dashboard/policies")
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[?(@.slug == '%s')]", slug).isEmpty());

        mockMvc.perform(get("/api/dashboard/policies/deleted")
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[?(@.slug == '%s')]", slug).isNotEmpty());

        mockMvc.perform(patch("/api/dashboard/policies/{id}/restore", id)
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/dashboard/policies/{slug}", slug)
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/dashboard/policies/{slug}", slug)
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isNoContent());
        mockMvc.perform(delete("/api/dashboard/policies/{id}/permanent", id)
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isNoContent());
        Integer remaining = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM store_policies WHERE id = ?", Integer.class, id);
        assertThat(remaining).isZero();

        String liveSlug = createPolicy("Live Policy " + suffix, "Live content", false);
        Long liveId = jdbcTemplate.queryForObject(
                "SELECT id FROM store_policies WHERE slug = ?", Long.class, liveSlug);
        mockMvc.perform(delete("/api/dashboard/policies/{id}/permanent", liveId)
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isConflict());
    }

    @Test
    void dashboardPolicyListWorksOutsideSession() {
        assertThatCode(() -> storePolicyService.getAll(new LookupFilterRequest()))
                .doesNotThrowAnyException();
        assertThatCode(() -> storePolicyService.getAllDeleted(new LookupFilterRequest()))
                .doesNotThrowAnyException();
    }
}
