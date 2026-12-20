package com.nocteon.nocteon_api.monitoring.filter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.nocteon.nocteon_api.monitoring.enums.AlertSeverity;
import com.nocteon.nocteon_api.monitoring.enums.AlertType;
import com.nocteon.nocteon_api.monitoring.service.AlertService;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;

/**
 * Watches every non-actuator HTTP request and raises one alert when it ends
 * in a 5xx (or throws before Spring MVC can turn it into a response).
 *
 * <p>4xx responses are normal client errors and do not alert; the alert
 * cooldown in {@link AlertService} keeps a broken endpoint from flooding the
 * table while still surfacing it once per window.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
public class HttpErrorAlertFilter extends OncePerRequestFilter {

    private final AlertService alertService;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI() != null && request.getRequestURI().startsWith("/actuator");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        try {
            filterChain.doFilter(request, response);
        } catch (ServletException | IOException | RuntimeException ex) {
            // A committed response is a client disconnect mid-stream (for
            // example an SSE subscriber closing the tab), not a server fault.
            if (!response.isCommitted()) {
                raise(request, 500, ex.getClass().getSimpleName());
            }
            throw ex;
        }

        int status = response.getStatus();
        if (status >= 500) {
            raise(request, status, null);
        }
    }

    private void raise(HttpServletRequest request, int status, String errorType) {
        Map<String, Object> context = new LinkedHashMap<>();
        String method = request.getMethod();
        String path = request.getRequestURI();
        context.put("method", method);
        context.put("path", path);
        context.put("status", status);
        if (errorType != null) {
            context.put("errorType", errorType);
        }

        String dedupeKey = method + ":" + path + ":" + status;
        alertService.raise(
                AlertType.HTTP_SERVER_ERROR,
                AlertSeverity.CRITICAL,
                "HTTP " + status + " on " + method + " " + path
                        + (errorType == null ? "" : " (" + errorType + ")"),
                dedupeKey,
                context);
    }
}
