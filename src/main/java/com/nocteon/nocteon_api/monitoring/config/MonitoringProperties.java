package com.nocteon.nocteon_api.monitoring.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

import lombok.Getter;
import lombok.Setter;

/**
 * Operational alerting settings.</p>
 *
 * <p>{@code alert-cooldown} is per alert type + dedupe key: one broken endpoint
 * cannot flood the table, the log or the webhook. Set it to {@code 0s} in tests
 * that deliberately raise the same alert twice.
 */
@ConfigurationProperties(prefix = "nocteon.monitoring")
@Getter
@Setter
public class MonitoringProperties {

    /** Optional Slack-compatible incoming-webhook URL. Blank logs + persists only. */
    private String alertWebhookUrl = "";

    private Duration alertCooldown = Duration.ofMinutes(5);
}
