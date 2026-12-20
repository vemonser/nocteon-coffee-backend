package com.nocteon.nocteon_api.monitoring.controller;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nocteon.nocteon_api.common.dto.ApiResponse;
import com.nocteon.nocteon_api.monitoring.dto.SystemAlertResponse;
import com.nocteon.nocteon_api.monitoring.entity.SystemAlert;
import com.nocteon.nocteon_api.monitoring.service.AlertService;

import lombok.RequiredArgsConstructor;

/**
 * Read-only view of recent operational alerts for the dashboard.
 *
 * <p>The dashboard gate ({@code dashboard:read}) already covers the path; the
 * method additionally requires {@code audit:read} so only ADMIN/MODERATOR can
 * inspect internal failure details.
 */
@RestController
@RequestMapping("/api/dashboard/alerts")
@RequiredArgsConstructor
public class AlertController {

    private final AlertService alertService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @GetMapping
    @PreAuthorize("hasAuthority('audit:read')")
    public ResponseEntity<ApiResponse<List<SystemAlertResponse>>> getRecentAlerts(
            @RequestParam(defaultValue = "50") int limit) {
        List<SystemAlertResponse> alerts = alertService.recentAlerts(limit).stream()
                .map(this::toResponse)
                .toList();
        return ResponseEntity.ok(ApiResponse.success(alerts, "Alerts retrieved"));
    }

    private SystemAlertResponse toResponse(SystemAlert alert) {
        Object context = null;
        if (alert.getContext() != null && !alert.getContext().isBlank()) {
            try {
                context = objectMapper.readValue(alert.getContext(), Object.class);
            } catch (Exception ex) {
                context = alert.getContext();
            }
        }
        return new SystemAlertResponse(
                alert.getId(),
                alert.getType(),
                alert.getSeverity(),
                alert.getMessage(),
                context,
                alert.getCreatedAt());
    }
}
