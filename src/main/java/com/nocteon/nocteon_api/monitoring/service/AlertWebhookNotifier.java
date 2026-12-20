package com.nocteon.nocteon_api.monitoring.service;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import com.nocteon.nocteon_api.monitoring.config.MonitoringProperties;
import com.nocteon.nocteon_api.monitoring.entity.SystemAlert;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Sends alerts to an optional Slack-compatible incoming webhook on the
 * notification executor, so a slow third party never blocks a request or the
 * alert writer's transaction. The payload is {@code {"text": "..."}} because
 * Slack, Mattermost and several chat ops bridges accept that shape directly.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AlertWebhookNotifier {

    private final RestTemplate restTemplate;
    private final MonitoringProperties properties;

    @Async("alertTaskExecutor")
    public void sendAsync(SystemAlert alert) {
        String url = properties.getAlertWebhookUrl();
        if (url == null || url.isBlank()) {
            return;
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("text", "[Nocteon " + alert.getSeverity() + "] " + alert.getType()
                + ": " + alert.getMessage() + " | " + alert.getContext());
        try {
            restTemplate.postForEntity(url, payload, String.class);
        } catch (Exception ex) {
            log.error("Alert webhook delivery failed for alert {} type={}",
                    alert.getId(), alert.getType(), ex);
        }
    }
}
