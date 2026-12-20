package com.nocteon.nocteon_api.monitoring.service;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.nocteon.nocteon_api.monitoring.entity.SystemAlert;
import com.nocteon.nocteon_api.monitoring.repository.SystemAlertRepository;

import lombok.RequiredArgsConstructor;

/**
 * Persists one alert.
 *
 * <p>Joins the caller's transaction when there is one (the payment webhook
 * path) so the alert uses the SAME pooled connection instead of opening a
 * second one while row locks are held; a rolled-back capture therefore does
 * not leave an alert claiming it happened. Called outside a transaction (the
 * HTTP 5xx filter) it opens a short one for the insert.
 */
@Component
@RequiredArgsConstructor
public class AlertStore {

    private final SystemAlertRepository alertRepository;

    @Transactional
    public SystemAlert persist(SystemAlert alert) {
        return alertRepository.saveAndFlush(alert);
    }
}
