package com.nocteon.nocteon_api.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.common.ratelimit.RateLimiterService;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * Proves the per-account OTP budget is read from configuration instead of a
 * Java constant: overriding application.security.otp.account-max-requests
 * changes how many attempts an account gets before the bucket is exhausted.
 */
@SpringBootTest(
        classes = NocteonApiApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "application.security.otp.account-max-requests=2",
                "application.security.otp.account-window-minutes=5"
        })
class OtpAttemptLimitConfigurableIntegrationTest {

    @Autowired
    private RateLimiterService rateLimiterService;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Test
    void configuredBudgetAppliesToVerifyEmail() {
        String email = "otp-config-verify-" + UUID.randomUUID() + "@example.test";

        assertThat(rateLimiterService.tryConsumeVerifyEmail(freshIp(), email)).isTrue();
        assertThat(rateLimiterService.tryConsumeVerifyEmail(freshIp(), email.toUpperCase())).isTrue();
        assertThat(rateLimiterService.tryConsumeVerifyEmail(freshIp(), email))
                .as("third request must be rejected when the configured budget is 2")
                .isFalse();

        assertThat(rateLimiterService.tryConsumeVerifyEmail(
                freshIp(), "otp-config-other-" + UUID.randomUUID() + "@example.test"))
                .as("another account keeps its own budget")
                .isTrue();
    }

    @Test
    void configuredBudgetAppliesToResetPassword() {
        String email = "otp-config-reset-" + UUID.randomUUID() + "@example.test";

        assertThat(rateLimiterService.tryConsumeResetPassword(freshIp(), email)).isTrue();
        assertThat(rateLimiterService.tryConsumeResetPassword(freshIp(), email)).isTrue();
        assertThat(rateLimiterService.tryConsumeResetPassword(freshIp(), email))
                .as("third request must be rejected when the configured budget is 2")
                .isFalse();
    }

    private String freshIp() {
        return "10.43." + (int) (Math.random() * 250) + "." + (int) (Math.random() * 250)
                + "-" + UUID.randomUUID();
    }
}
