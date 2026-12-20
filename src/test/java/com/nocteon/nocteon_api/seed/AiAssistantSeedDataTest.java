package com.nocteon.nocteon_api.seed;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.support.TestJwtKeys;

@SpringBootTest(
        classes = NocteonApiApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class AiAssistantSeedDataTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Test
    void newBrewingMethodsHaveBilingualNamesAndGuides() {
        for (String slug : List.of("turkish", "moka-pot", "filter")) {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                    SELECT t.language, t.name, t.description
                    FROM brewing_method_translations t
                    JOIN brewing_methods b ON b.id = t.brewing_method_id
                    WHERE b.slug = ? AND t.language IN ('ar', 'en')
                    """, slug);

            assertThat(rows)
                    .as("method %s must have Arabic and English translations", slug)
                    .hasSize(2);
            assertThat(rows).extracting(row -> row.get("language"))
                    .containsExactlyInAnyOrder("ar", "en");
            assertThat(rows).allSatisfy(row -> {
                assertThat((String) row.get("name")).isNotBlank();
                assertThat((String) row.get("description")).isNotBlank();
            });
        }
    }

    @Test
    void noBrewingMethodHasAnEmptyEnglishOrArabicGuide() {
        Integer emptyGuides = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM brewing_method_translations t
                JOIN brewing_methods b ON b.id = t.brewing_method_id
                WHERE b.deleted_at IS NULL
                  AND t.language IN ('ar', 'en')
                  AND (t.description IS NULL OR btrim(t.description) = '')
                """, Integer.class);
        assertThat(emptyGuides).isZero();

        Integer methodsWithBothLanguages = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT b.id
                    FROM brewing_methods b
                    JOIN brewing_method_translations t ON t.brewing_method_id = b.id
                    WHERE b.deleted_at IS NULL AND t.language IN ('ar', 'en')
                    GROUP BY b.id
                    HAVING COUNT(DISTINCT t.language) = 2
                ) complete_methods
                """, Integer.class);
        Integer liveMethods = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM brewing_methods WHERE deleted_at IS NULL", Integer.class);
        assertThat(methodsWithBothLanguages).isEqualTo(liveMethods);
    }

    @Test
    void brazilMogianaRanksExcellentForTurkishWithSeededScore() {
        Integer turkishScore = jdbcTemplate.queryForObject("""
                SELECT pbm.score
                FROM product_brewing_methods pbm
                JOIN products p ON p.id = pbm.product_id
                JOIN brewing_methods b ON b.id = pbm.brewing_method_id
                WHERE p.slug = 'brazil-mogiana' AND b.slug = 'turkish'
                """, Integer.class);
        assertThat(turkishScore).isEqualTo(98);

        Integer filterScore = jdbcTemplate.queryForObject("""
                SELECT pbm.score
                FROM product_brewing_methods pbm
                JOIN products p ON p.id = pbm.product_id
                JOIN brewing_methods b ON b.id = pbm.brewing_method_id
                WHERE p.slug = 'brazil-mogiana' AND b.slug = 'filter'
                """, Integer.class);
        assertThat(filterScore).isEqualTo(86);

        Integer mokaScore = jdbcTemplate.queryForObject("""
                SELECT pbm.score
                FROM product_brewing_methods pbm
                JOIN products p ON p.id = pbm.product_id
                JOIN brewing_methods b ON b.id = pbm.brewing_method_id
                WHERE p.slug = 'brazil-mogiana' AND b.slug = 'moka-pot'
                """, Integer.class);
        assertThat(mokaScore).isEqualTo(94);

        Integer linksForSeededCoffees = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM product_brewing_methods pbm
                JOIN products p ON p.id = pbm.product_id
                JOIN brewing_methods b ON b.id = pbm.brewing_method_id
                WHERE p.slug IN ('ethiopia-yirgacheffe', 'colombia-huila', 'kenya-nyeri', 'brazil-mogiana')
                  AND b.slug IN ('turkish', 'moka-pot', 'filter')
                """, Integer.class);
        assertThat(linksForSeededCoffees).isEqualTo(12);
    }

    @Test
    void draftPoliciesAreSeededUnpublishedInBothLanguages() {
        for (String slug : List.of("returns", "usage", "shipping")) {
            Boolean published = jdbcTemplate.queryForObject(
                    "SELECT is_published FROM store_policies WHERE slug = ? AND deleted_at IS NULL",
                    Boolean.class, slug);
            assertThat(published).as("seeded policy %s must stay unpublished", slug).isFalse();

            List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                    SELECT t.language, t.title, t.content
                    FROM store_policy_translations t
                    JOIN store_policies p ON p.id = t.policy_id
                    WHERE p.slug = ? AND t.language IN ('ar', 'en')
                    """, slug);
            assertThat(rows).hasSize(2);
            assertThat(rows).extracting(row -> row.get("language"))
                    .containsExactlyInAnyOrder("ar", "en");
            assertThat(rows).allSatisfy(row -> {
                assertThat((String) row.get("title")).isNotBlank();
                assertThat((String) row.get("content")).isNotBlank();
            });
        }
    }

    @Test
    void adminRoleHasPolicyPermissions() {
        List<String> permissions = jdbcTemplate.queryForList("""
                SELECT permission
                FROM role_permissions
                WHERE role_name = 'ADMIN'
                  AND permission IN ('policy:read', 'policy:create', 'policy:update', 'policy:delete')
                """, String.class);

        assertThat(permissions).containsExactlyInAnyOrder(
                "policy:read", "policy:create", "policy:update", "policy:delete");
    }
}
