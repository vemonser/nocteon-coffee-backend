package com.nocteon.nocteon_api.monitoring.service;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import com.nocteon.nocteon_api.monitoring.config.MonitoringProperties;
import com.nocteon.nocteon_api.monitoring.entity.SystemAlert;
import com.nocteon.nocteon_api.monitoring.enums.AlertSeverity;
import com.nocteon.nocteon_api.monitoring.enums.AlertType;

class AlertWebhookNotifierTest {

    private SystemAlert alert() {
        return SystemAlert.builder()
                .id(7L)
                .type(AlertType.HTTP_SERVER_ERROR)
                .severity(AlertSeverity.CRITICAL)
                .message("HTTP 500 on GET /api/boom")
                .context("{\"status\":500}")
                .build();
    }

    @Test
    void postsSlackCompatibleTextPayloadWhenConfigured() {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        MonitoringProperties properties = new MonitoringProperties();
        properties.setAlertWebhookUrl("https://hooks.test/alerts");

        server.expect(requestTo("https://hooks.test/alerts"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("Nocteon CRITICAL")))
                .andExpect(content().string(containsString("HTTP_SERVER_ERROR")))
                .andExpect(content().string(containsString("/api/boom")))
                .andRespond(withSuccess());

        new AlertWebhookNotifier(restTemplate, properties).sendAsync(alert());

        server.verify();
    }

    @Test
    void blankUrlDoesNotTouchHttp() {
        RestTemplate restTemplate = mock(RestTemplate.class);
        MonitoringProperties properties = new MonitoringProperties();
        properties.setAlertWebhookUrl("");

        new AlertWebhookNotifier(restTemplate, properties).sendAsync(alert());

        verifyNoInteractions(restTemplate);
    }
}
