package com.nocteon.nocteon_api.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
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
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * QA-103 (remediation discovery, W1): the product-option write endpoints
 * imported Swagger's {@code io.swagger.v3.oas.annotations.parameters.RequestBody}
 * instead of Spring's, so POST/PUT/PATCH never bound the body and every call
 * answered 400 before the service ran.
 *
 * <p>The test drives the real route and asserts the write reached the database,
 * so a body that is ignored cannot pass: a missing binding would 400 and no row
 * would exist.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class ProductOptionWriteIntegrationTest {

    private static final SimpleGrantedAuthority DASHBOARD =
            new SimpleGrantedAuthority("dashboard:read");
    private static final SimpleGrantedAuthority OPTION_CREATE =
            new SimpleGrantedAuthority("product_option:create");
    private static final SimpleGrantedAuthority OPTION_UPDATE =
            new SimpleGrantedAuthority("product_option:update");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    private String suffix;
    private String englishName;
    private Long optionId;

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        englishName = "Audit Qa Option " + suffix;
        optionId = null;
    }

    @AfterEach
    void cleanUp() {
        if (optionId != null) {
            jdbcTemplate.update(
                    "delete from product_option_translations where option_id = ?", optionId);
            jdbcTemplate.update("delete from audit_logs where entity_type = 'ProductOption' "
                    + "and entity_id = ?", optionId);
            jdbcTemplate.update("delete from product_options where id = ?", optionId);
        }
    }

    @Test
    void createBindsTheBodyAndPersistsTheTranslations() throws Exception {
        String body = """
                {
                  "sortOrder": 7,
                  "translations": [
                    { "language": "en", "name": "%s" },
                    { "language": "ar", "name": "خيار تدقيق" }
                  ]
                }
                """.formatted(englishName);

        MvcResult result = mockMvc.perform(post("/api/dashboard/product-options")
                        .with(user("admin").authorities(DASHBOARD, OPTION_CREATE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").isNumber())
                .andExpect(jsonPath("$.data.sortOrder").value(7))
                .andReturn();

        JsonNode response = objectMapper.readTree(result.getResponse().getContentAsString());
        optionId = response.path("data").path("id").asLong();
        String slug = response.path("data").path("slug").asText();
        assertThat(slug).as("the slug is generated from the bound English name")
                .isEqualTo(englishName.toLowerCase().replace(' ', '-'));

        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from product_option_translations where option_id = ?",
                Integer.class, optionId))
                .as("both translations came from the request body")
                .isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "select name from product_option_translations where option_id = ? and language = 'ar'",
                String.class, optionId))
                .isEqualTo("خيار تدقيق");
    }

    @Test
    void updateBindsTheBodyAndRewritesTheEnglishName() throws Exception {
        optionId = createOption();
        String renamed = "Audit Renamed " + suffix;

        mockMvc.perform(put("/api/dashboard/product-options/" + optionId)
                        .with(user("admin").authorities(DASHBOARD, OPTION_UPDATE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sortOrder": 3,
                                  "translations": [
                                    { "language": "en", "name": "%s" },
                                    { "language": "ar", "name": "خيار معاد" }
                                  ]
                                }
                                """.formatted(renamed)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(optionId))
                .andExpect(jsonPath("$.data.sortOrder").value(3));

        assertThat(jdbcTemplate.queryForObject(
                "select name from product_option_translations where option_id = ? and language = 'en'",
                String.class, optionId))
                .isEqualTo(renamed);
        assertThat(jdbcTemplate.queryForObject(
                "select sort_order from product_options where id = ?", Integer.class, optionId))
                .isEqualTo(3);
    }

    /** The update test needs an existing option; create it through the route too. */
    private Long createOption() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/dashboard/product-options")
                        .with(user("admin").authorities(DASHBOARD, OPTION_CREATE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "translations": [
                                    { "language": "en", "name": "%s" },
                                    { "language": "ar", "name": "خيار تدقيق" }
                                  ]
                                }
                                """.formatted(englishName)))
                .andExpect(status().isCreated())
                .andReturn();
        optionId = objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data").path("id").asLong();
        return optionId;
    }
}
