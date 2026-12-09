package com.nocteon.nocteon_api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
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
 * QA-101: an admin can create a user through {@code POST /api/dashboard/users}.
 *
 * <p>The builder never set {@code users.provider}, a NOT NULL column with no
 * database default, so every create failed on the constraint and the generic
 * DataIntegrityViolation handler answered 409 "Duplicate entry — this item
 * already exists" for a payload whose username, e-mail and phone were fresh.
 *
 * <p>Each test uses a random username/e-mail/phone so a leftover row from an
 * earlier run cannot make the assertion pass or fail for the wrong reason.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class AdminUserCreationIntegrationTest {

    private static final SimpleGrantedAuthority DASHBOARD =
            new SimpleGrantedAuthority("dashboard:read");
    private static final SimpleGrantedAuthority USER_CREATE =
            new SimpleGrantedAuthority("user:create");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    private String suffix;
    private String username;
    private String email;
    private String phone;

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8).replace("-", "");
        username = "audit_qa_" + suffix;
        email = "audit-qa-" + suffix + "@example.test";
        phone = "015" + String.format("%08d", Math.abs(suffix.hashCode()) % 100_000_000);
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("delete from user_profiles where user_id in "
                + "(select id from users where username = ?)", username);
        jdbcTemplate.update("delete from users where username = ?", username);
    }

    @Test
    void afreshPayloadCreatesAUserWithProviderLocal() throws Exception {
        String body = """
                {
                  "firstName": "Audit",
                  "lastName": "Qa",
                  "username": "%s",
                  "phone": "%s",
                  "email": "%s",
                  "password": "AuditQa#2026x",
                  "role": "CUSTOMER"
                }
                """.formatted(username, phone, email);

        mockMvc.perform(post("/api/dashboard/users")
                        .with(user("admin").authorities(DASHBOARD, USER_CREATE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").isNumber())
                .andExpect(jsonPath("$.data.username").value(username))
                .andExpect(jsonPath("$.data.email").value(email))
                .andExpect(jsonPath("$.data.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andExpect(jsonPath("$.data.firstName").value("Audit"))
                .andExpect(jsonPath("$.data.lastName").value("Qa"));

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "select provider, role, enabled, is_active, password from users where username = ?",
                username);
        assertThat(row.get("provider")).as("users.provider is NOT NULL and must be a real provider")
                .isEqualTo("LOCAL");
        assertThat(row.get("role")).isEqualTo("CUSTOMER");
        assertThat(row.get("enabled")).isEqualTo(true);
        assertThat(row.get("is_active")).isEqualTo(true);
        assertThat((String) row.get("password"))
                .as("the password is stored hashed, never as the request value")
                .isNotEqualTo("AuditQa#2026x");

        Map<String, Object> profile = jdbcTemplate.queryForMap(
                "select first_name, last_name, phone from user_profiles where user_id = "
                        + "(select id from users where username = ?)", username);
        assertThat(profile.get("first_name")).isEqualTo("Audit");
        assertThat(profile.get("last_name")).isEqualTo("Qa");
        assertThat(profile.get("phone")).isEqualTo(phone);
    }

    @Test
    void aBlankRoleDefaultsToCustomerInsteadOfViolatingTheNotNullColumn() throws Exception {
        String body = """
                {
                  "firstName": "Audit",
                  "lastName": "Qa",
                  "username": "%s",
                  "phone": "%s",
                  "email": "%s",
                  "password": "AuditQa#2026x"
                }
                """.formatted(username, phone, email);

        mockMvc.perform(post("/api/dashboard/users")
                        .with(user("admin").authorities(DASHBOARD, USER_CREATE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.role").value("CUSTOMER"));

        assertThat(jdbcTemplate.queryForObject(
                "select role from users where username = ?", String.class, username))
                .isEqualTo("CUSTOMER");
    }

    @Test
    void aUserCreateOnlyPrincipalCannotMintAnAdmin() throws Exception {
        String body = """
                {
                  "firstName": "Audit",
                  "lastName": "Qa",
                  "username": "%s",
                  "phone": "%s",
                  "email": "%s",
                  "password": "AuditQa#2026x",
                  "role": "ADMIN"
                }
                """.formatted(username, phone, email);

        mockMvc.perform(post("/api/dashboard/users")
                        .with(user("provisioner").authorities(DASHBOARD, USER_CREATE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());

        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from users where username = ?", Integer.class, username))
                .as("a principal without user:change_role must not create the account at all")
                .isZero();
    }
}
