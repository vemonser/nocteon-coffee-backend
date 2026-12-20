package com.nocteon.nocteon_api.monitoring.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nocteon.nocteon_api.monitoring.config.MonitoringProperties;
import com.nocteon.nocteon_api.monitoring.entity.SystemAlert;
import com.nocteon.nocteon_api.monitoring.enums.AlertSeverity;
import com.nocteon.nocteon_api.monitoring.enums.AlertType;
import com.nocteon.nocteon_api.monitoring.repository.SystemAlertRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Raises an operational alert: applies the per-key cooldown, stores a durable
 * row, writes a structured log line and hands the alert to the optional
 * webhook notifier. Alerting must NEVER break the business request that raised
 * it, so persistence and delivery failures are swallowed after being logged.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AlertService {

    private final AlertStore alertStore;
    private final AlertWebhookNotifier webhookNotifier;
    private final SystemAlertRepository alertRepository;
    private final MonitoringProperties properties;

    private static final int MAX_TRACKED_KEYS = 10_000;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ConcurrentMap<String, Long> lastRaisedAt = new ConcurrentHashMap<>();

    public void raise(AlertType type, AlertSeverity severity, String message,
            String dedupeKey, Map<String, Object> context) {
        long now = System.currentTimeMillis();
        String cooldownKey = type.name() + ":" + (dedupeKey == null ? "" : dedupeKey);
        long cooldownMs = properties.getAlertCooldown() == null
                ? 0L
                : Math.max(0L, properties.getAlertCooldown().toMillis());
        AtomicBoolean allowed = new AtomicBoolean(false);

        lastRaisedAt.compute(cooldownKey, (key, previous) -> {
            if (previous != null && cooldownMs > 0 && now - previous < cooldownMs) {
                return previous;
            }
            allowed.set(true);
            return now;
        });
        if (!allowed.get()) {
            log.debug("Suppressed duplicate alert type={} key={} within cooldown", type, dedupeKey);
            return;
        }
        if (lastRaisedAt.size() > MAX_TRACKED_KEYS) {
            lastRaisedAt.entrySet().removeIf(entry -> now - entry.getValue() >= cooldownMs);
            int overflow = lastRaisedAt.size() - MAX_TRACKED_KEYS;
            if (overflow > 0) {
                lastRaisedAt.keySet().stream().limit(overflow).toList().forEach(lastRaisedAt::remove);
            }
        }

        String contextJson = toJson(context);
        SystemAlert toPersist = SystemAlert.builder()
                .type(type)
                .severity(severity)
                .message(message)
                .context(contextJson)
                .build();

        SystemAlert saved;
        try {
            saved = alertStore.persist(toPersist);
        } catch (Exception ex) {
            log.error("Could not persist system alert type={} message={}", type, message, ex);
            return;
        }

        if (severity == AlertSeverity.CRITICAL) {
            log.error("SYSTEM_ALERT type={} severity={} message={} context={}",
                    type, severity, message, contextJson);
        } else {
            log.warn("SYSTEM_ALERT type={} severity={} message={} context={}",
                    type, severity, message, contextJson);
        }
        notifyAfterCommit(saved, type);
    }

    private void notifyAfterCommit(SystemAlert saved, AlertType type) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            dispatchWebhook(saved, type);
                        }
                    });
        } else {
            dispatchWebhook(saved, type);
        }
    }

    private void dispatchWebhook(SystemAlert saved, AlertType type) {
        try {
            webhookNotifier.sendAsync(saved);
        } catch (Exception ex) {
            log.error("Could not queue alert webhook type={} alertId={}", type, saved.getId(), ex);
        }
    }

    /** Recent alerts newest first; bounded so a dashboard cannot ask for the whole table. */
    @Transactional(readOnly = true)
    public List<SystemAlert> recentAlerts(int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 200);
        return alertRepository.findAllByOrderByCreatedAtDescIdDesc(PageRequest.of(0, safeLimit));
    }

    private String toJson(Map<String, Object> context) {
        if (context == null || context.isEmpty()) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(new LinkedHashMap<>(context));
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }
}
