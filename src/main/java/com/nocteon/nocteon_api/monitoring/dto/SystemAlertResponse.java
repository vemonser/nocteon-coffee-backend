package com.nocteon.nocteon_api.monitoring.dto;

import java.time.Instant;

import com.nocteon.nocteon_api.monitoring.enums.AlertSeverity;
import com.nocteon.nocteon_api.monitoring.enums.AlertType;

public record SystemAlertResponse(
        Long id,
        AlertType type,
        AlertSeverity severity,
        String message,
        Object context,
        Instant createdAt) {
}
