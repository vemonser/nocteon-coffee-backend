package com.nocteon.nocteon_api.common.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;

/**
 * Refuses to start the prod profile on the local defaults.
 *
 * <p>{@code application.yaml} falls back to {@code postgres/postgres} and
 * {@code localhost} so a developer can run with no environment at all. In
 * production those defaults mean the deployment silently talks to a local,
 * unauthenticated database or accepts any origin — and nothing in the profile
 * said so. This guard turns that into a startup failure with a list of every
 * unsafe value, not one at a time.
 *
 * <p>It only checks values the application already needs; it never invents a
 * secret or a host.
 */
@Slf4j
@Component
@Profile("prod")
public class ProdConfigGuard {

    private final String datasourceUrl;
    private final String datasourcePassword;
    private final String corsOrigins;
    private final String paymobHmacSecret;

    /**
     * Test-only escape hatch. The prod-profile smoke test boots the context with
     * local defaults on purpose; the guard's own unit test exercises the rules.
     * Production must leave this at its default ({@code true}).
     */
    @Value("${nocteon.prod-guard.enabled:true}")
    private boolean enabled;

    public ProdConfigGuard(
            @Value("${spring.datasource.url:}") String datasourceUrl,
            @Value("${spring.datasource.password:}") String datasourcePassword,
            @Value("${CORS_ALLOWED_ORIGINS:}") String corsOrigins,
            @Value("${application.paymob.hmac-secret:}") String paymobHmacSecret) {
        this.datasourceUrl = datasourceUrl;
        this.datasourcePassword = datasourcePassword;
        this.corsOrigins = corsOrigins;
        this.paymobHmacSecret = paymobHmacSecret;
    }

    @PostConstruct
    void validate() {
        if (!enabled) {
            log.warn("ProdConfigGuard is disabled by nocteon.prod-guard.enabled=false; "
                    + "production defaults are not being checked.");
            return;
        }
        List<String> problems = violations(datasourceUrl, datasourcePassword, corsOrigins, paymobHmacSecret);
        if (!problems.isEmpty()) {
            throw new IllegalStateException(
                    "Production configuration is not safe: " + String.join("; ", problems));
        }
    }

    /** Package-visible so a unit test can prove each rule without starting Spring. */
    static List<String> violations(String url, String password, String origins, String hmacSecret) {
        List<String> problems = new ArrayList<>();
        if (url == null || url.isBlank() || url.toLowerCase(Locale.ROOT).contains("localhost")) {
            problems.add("spring.datasource.url must point at the production database, not localhost");
        }
        if (password == null || password.isBlank() || "postgres".equals(password)) {
            problems.add("spring.datasource.password must be set and must not be the local default");
        }
        if (origins == null || origins.isBlank() || origins.toLowerCase(Locale.ROOT).contains("localhost")) {
            problems.add("CORS_ALLOWED_ORIGINS must name the production origins");
        }
        if (hmacSecret == null || hmacSecret.isBlank()) {
            problems.add("application.paymob.hmac-secret must be set so payment webhooks can be verified");
        }
        return problems;
    }
}
