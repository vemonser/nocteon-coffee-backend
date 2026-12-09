package com.nocteon.nocteon_api.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ProdConfigGuardTest {

    @Test
    void productionValuesPass() {
        assertThat(ProdConfigGuard.violations(
                "jdbc:postgresql://db.internal:5432/nocteon", "s3cret", "https://shop.example",
                "hmac-secret"))
                .isEmpty();
    }

    @Test
    void theYamlDefaultsAreEveryOneAViolation() {
        assertThat(ProdConfigGuard.violations(
                "jdbc:postgresql://localhost:5432/nocteon_db", "postgres",
                "http://localhost:4200", ""))
                .hasSize(4);
    }

    @Test
    void aBlankPasswordIsAViolationEvenOnTheRightHost() {
        assertThat(ProdConfigGuard.violations(
                "jdbc:postgresql://db.internal:5432/nocteon", " ", "https://shop.example",
                "hmac-secret"))
                .containsExactly("spring.datasource.password must be set and must not be the local default");
    }

    @Test
    void aBlankPaymobHmacSecretIsAViolation() {
        assertThat(ProdConfigGuard.violations(
                "jdbc:postgresql://db.internal:5432/nocteon", "s3cret",
                "https://shop.example", " "))
                .containsExactly("application.paymob.hmac-secret must be set so payment webhooks can be verified");
    }
}
