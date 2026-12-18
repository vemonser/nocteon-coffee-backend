package com.nocteon.nocteon_api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Locale;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * The per-account OTP request budget is shared across IPs.
 *
 * <p>The per-code five-failure burn only protects one issued code; a caller
 * who cycles fresh codes from different IPs must still hit an account-level
 * ceiling. The budget is keyed by the normalized e-mail so changing the case
 * of the address does not mint a fresh bucket.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class OtpAttemptLimitIntegrationTest {

    private static final int ACCOUNT_BUDGET = 10;

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    private String uniqueEmail(String label) {
        return "otp-" + label + "-" + UUID.randomUUID() + "@example.test";
    }

    private String freshIp() {
        long value = UUID.randomUUID().getMostSignificantBits() & 0xFFFFL;
        return "10.42." + ((value >> 8) & 0xFF) + "." + (value & 0xFF);
    }

    private String verifyBody(String email) {
        return """
                {"email": "%s", "otp": "000000"}
                """.formatted(email);
    }

    private String resetBody(String email) {
        return """
                {
                  "email": "%s",
                  "otp": "000000",
                  "newPassword": "Xk9#mP2$vL7@qR4!",
                  "confirmPassword": "Xk9#mP2$vL7@qR4!"
                }
                """.formatted(email);
    }

    @Test
    void verifyEmailAccountBudgetIsSharedAcrossIpsAndEmailCase() throws Exception {
        String email = uniqueEmail("verify");
        String normalized = email.toLowerCase(Locale.ROOT);

        for (int attempt = 1; attempt <= ACCOUNT_BUDGET; attempt++) {
            String variant = attempt % 2 == 0 ? email.toUpperCase(Locale.ROOT) : email;
            int current = attempt;
            mockMvc.perform(post("/api/auth/verify-email")
                            .with(request -> {
                                request.setRemoteAddr(freshIp());
                                return request;
                            })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(verifyBody(variant)))
                    .andExpect(result -> assertThat(result.getResponse().getStatus())
                            .as("attempt %d must still pass the per-account budget", current)
                            .isNotEqualTo(429));
        }

        mockMvc.perform(post("/api/auth/verify-email")
                        .with(request -> {
                            request.setRemoteAddr(freshIp());
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(verifyBody(normalized)))
                .andExpect(status().isTooManyRequests());

        mockMvc.perform(post("/api/auth/verify-email")
                        .with(request -> {
                            request.setRemoteAddr(freshIp());
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(verifyBody(uniqueEmail("other-verify"))))
                .andExpect(result -> assertThat(result.getResponse().getStatus())
                        .as("another account must keep its own budget")
                        .isNotEqualTo(429));
    }

    @Test
    void resetPasswordAccountBudgetIsSharedAcrossIpsAndEmailCase() throws Exception {
        String email = uniqueEmail("reset");
        String normalized = email.toLowerCase(Locale.ROOT);

        for (int attempt = 1; attempt <= ACCOUNT_BUDGET; attempt++) {
            String variant = attempt % 2 == 0 ? email.toUpperCase(Locale.ROOT) : email;
            int current = attempt;
            mockMvc.perform(post("/api/auth/reset-password")
                            .with(request -> {
                                request.setRemoteAddr(freshIp());
                                return request;
                            })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(resetBody(variant)))
                    .andExpect(result -> assertThat(result.getResponse().getStatus())
                            .as("attempt %d must still pass the per-account budget", current)
                            .isNotEqualTo(429));
        }

        mockMvc.perform(post("/api/auth/reset-password")
                        .with(request -> {
                            request.setRemoteAddr(freshIp());
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(resetBody(normalized)))
                .andExpect(status().isTooManyRequests());

        mockMvc.perform(post("/api/auth/reset-password")
                        .with(request -> {
                            request.setRemoteAddr(freshIp());
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(resetBody(uniqueEmail("other-reset"))))
                .andExpect(result -> assertThat(result.getResponse().getStatus())
                        .as("another account must keep its own budget")
                        .isNotEqualTo(429));
    }
}
