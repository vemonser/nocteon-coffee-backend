package com.nocteon.nocteon_api.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.common.dto.ApiResponse;
import com.nocteon.nocteon_api.monitoring.entity.SystemAlert;
import com.nocteon.nocteon_api.monitoring.enums.AlertSeverity;
import com.nocteon.nocteon_api.monitoring.enums.AlertType;
import com.nocteon.nocteon_api.monitoring.service.AlertWebhookNotifier;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * End to end monitoring/alerting: a payment webhook with a bad signature and an
 * unexpected HTTP 500 must leave durable alert rows, emit metrics, notify the
 * webhook bridge, and be visible only to staff.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
@Import(PaymentMonitoringIntegrationTest.ErrorProbeController.class)
class PaymentMonitoringIntegrationTest {

    private static final String HMAC_SECRET = "monitoring-integration-secret";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private AlertWebhookNotifier webhookNotifier;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
        registry.add("application.paymob.hmac-secret", () -> HMAC_SECRET);
        registry.add("nocteon.monitoring.alert-cooldown", () -> "0s");
    }

    @BeforeEach
    void cleanAlerts() {
        jdbcTemplate.update("delete from system_alerts");
    }

    @Test
    void invalidHmacWebhookRaisesAlertExposesMetricsAndStaffAlertsOnly() throws Exception {
        String body = """
                {
                  "type": "TRANSACTION",
                  "obj": {
                    "id": 777001,
                    "success": true,
                    "amount_cents": 15000,
                    "currency": "EGP",
                    "created_at": "2026-12-07T20:35:58",
                    "order": { "id": 999001 },
                    "source_data": { "pan": "", "sub_type": "", "type": "" }
                  }
                }
                """;

        mockMvc.perform(post("/api/orders/payment/webhook")
                        .param("hmac", "not-a-valid-signature")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        Integer rows = jdbcTemplate.queryForObject(
                "select count(*) from system_alerts where type = 'WEBHOOK_INVALID_HMAC'",
                Integer.class);
        assertThat(rows).isEqualTo(1);

        String context = jdbcTemplate.queryForObject(
                "select context from system_alerts where type = 'WEBHOOK_INVALID_HMAC'",
                String.class);
        assertThat(context).contains("\"transactionId\":\"777001\"");

        ArgumentCaptor<SystemAlert> alertCaptor = ArgumentCaptor.forClass(SystemAlert.class);
        verify(webhookNotifier).sendAsync(alertCaptor.capture());
        assertThat(alertCaptor.getValue().getType()).isEqualTo(AlertType.WEBHOOK_INVALID_HMAC);
        assertThat(alertCaptor.getValue().getSeverity()).isEqualTo(AlertSeverity.WARNING);

        SimpleGrantedAuthority auditRead = new SimpleGrantedAuthority("audit:read");
        SimpleGrantedAuthority dashboardRead = new SimpleGrantedAuthority("dashboard:read");

        mockMvc.perform(get("/actuator/prometheus")
                        .with(user("admin").authorities(auditRead)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("nocteon_payment_webhooks_total")))
                .andExpect(content().string(containsString("outcome=\"invalid_hmac\"")));

        mockMvc.perform(get("/actuator/prometheus")
                        .with(user("customer").authorities(new SimpleGrantedAuthority("order:read"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/dashboard/alerts")
                        .with(user("admin").authorities(dashboardRead, auditRead)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].type").value("WEBHOOK_INVALID_HMAC"))
                .andExpect(jsonPath("$.data[0].severity").value("WARNING"))
                .andExpect(jsonPath("$.data[0].context.transactionId").value("777001"));

        mockMvc.perform(get("/api/dashboard/alerts")
                        .with(user("dashboard-no-audit").authorities(dashboardRead)))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/dashboard/alerts")
                        .with(user("customer").authorities(new SimpleGrantedAuthority("order:read"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void anUnexpectedServerErrorBecomesACriticalAlert() throws Exception {
        mockMvc.perform(get("/api/test/boom")
                        .with(user("staff").authorities(new SimpleGrantedAuthority("order:read"))))
                .andExpect(status().isInternalServerError());

        Integer rows = jdbcTemplate.queryForObject(
                "select count(*) from system_alerts where type = 'HTTP_SERVER_ERROR'",
                Integer.class);
        assertThat(rows).isEqualTo(1);

        String context = jdbcTemplate.queryForObject(
                "select context from system_alerts where type = 'HTTP_SERVER_ERROR'",
                String.class);
        assertThat(context)
                .contains("\"method\":\"GET\"")
                .contains("\"path\":\"/api/test/boom\"")
                .contains("\"status\":500");

        ArgumentCaptor<SystemAlert> alertCaptor = ArgumentCaptor.forClass(SystemAlert.class);
        verify(webhookNotifier).sendAsync(alertCaptor.capture());
        assertThat(alertCaptor.getValue().getSeverity()).isEqualTo(AlertSeverity.CRITICAL);
        assertThat(alertCaptor.getValue().getMessage()).contains("/api/test/boom");
    }

    @Test
    void clientErrorsDoNotRaiseAlerts() throws Exception {
        mockMvc.perform(get("/api/test/missing")
                        .with(user("staff").authorities(new SimpleGrantedAuthority("order:read"))))
                .andExpect(status().isNotFound());

        Integer rows = jdbcTemplate.queryForObject("select count(*) from system_alerts", Integer.class);
        assertThat(rows).isZero();
        verifyNoInteractions(webhookNotifier);
    }

    @RestController
    static class ErrorProbeController {

        @GetMapping("/api/test/boom")
        public ApiResponse<Void> boom() {
            throw new IllegalStateException("boom for alert test");
        }
    }
}
