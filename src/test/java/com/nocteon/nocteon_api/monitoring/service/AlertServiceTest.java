package com.nocteon.nocteon_api.monitoring.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.nocteon.nocteon_api.monitoring.config.MonitoringProperties;
import com.nocteon.nocteon_api.monitoring.entity.SystemAlert;
import com.nocteon.nocteon_api.monitoring.enums.AlertSeverity;
import com.nocteon.nocteon_api.monitoring.enums.AlertType;
import com.nocteon.nocteon_api.monitoring.repository.SystemAlertRepository;

class AlertServiceTest {

    private AlertStore alertStore;
    private AlertWebhookNotifier notifier;
    private AlertService alertService;

    @BeforeEach
    void setUp() {
        alertStore = mock(AlertStore.class);
        notifier = mock(AlertWebhookNotifier.class);
        MonitoringProperties properties = new MonitoringProperties();
        properties.setAlertCooldown(Duration.ofMinutes(5));
        alertService = new AlertService(alertStore, notifier, mock(SystemAlertRepository.class), properties);
        when(alertStore.persist(any(SystemAlert.class))).thenAnswer(invocation -> {
            SystemAlert alert = invocation.getArgument(0);
            return alert;
        });
    }

    @Test
    void sameTypeAndDedupeKeyWithinCooldownCreatesOneAlert() {
        alertService.raise(AlertType.HTTP_SERVER_ERROR, AlertSeverity.CRITICAL,
                "HTTP 500 on GET /api/boom", "GET:/api/boom:500", Map.of("status", 500));
        alertService.raise(AlertType.HTTP_SERVER_ERROR, AlertSeverity.CRITICAL,
                "HTTP 500 on GET /api/boom", "GET:/api/boom:500", Map.of("status", 500));

        verify(alertStore, times(1)).persist(any(SystemAlert.class));
        verify(notifier, times(1)).sendAsync(any(SystemAlert.class));

        alertService.raise(AlertType.HTTP_SERVER_ERROR, AlertSeverity.CRITICAL,
                "HTTP 500 on GET /api/other", "GET:/api/other:500", Map.of("status", 500));
        verify(alertStore, times(2)).persist(any(SystemAlert.class));
    }

    @Test
    void contextIsStoredAsJson() {
        alertService.raise(AlertType.WEBHOOK_AMOUNT_MISMATCH, AlertSeverity.CRITICAL,
                "amount mismatch", "order:5", Map.of("paymentId", 9, "receivedAmountCents", 1000));

        ArgumentCaptor<SystemAlert> captor = ArgumentCaptor.forClass(SystemAlert.class);
        verify(alertStore).persist(captor.capture());
        assertThat(captor.getValue().getType()).isEqualTo(AlertType.WEBHOOK_AMOUNT_MISMATCH);
        assertThat(captor.getValue().getSeverity()).isEqualTo(AlertSeverity.CRITICAL);
        assertThat(captor.getValue().getContext())
                .contains("\"paymentId\":9")
                .contains("\"receivedAmountCents\":1000");
    }

    @Test
    void persistenceFailureNeverEscapesToTheBusinessRequest() {
        when(alertStore.persist(any(SystemAlert.class))).thenThrow(new RuntimeException("db down"));

        assertThatCode(() -> alertService.raise(AlertType.WEBHOOK_INVALID_HMAC,
                AlertSeverity.WARNING, "bad hmac", "payment-webhook", Map.of()))
                .doesNotThrowAnyException();

        verify(notifier, never()).sendAsync(any(SystemAlert.class));
    }
}
