package com.nocteon.nocteon_api.monitoring.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.nocteon.nocteon_api.monitoring.enums.AlertSeverity;
import com.nocteon.nocteon_api.monitoring.enums.AlertType;
import com.nocteon.nocteon_api.monitoring.service.AlertService;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;

class HttpErrorAlertFilterTest {

    @Test
    void a5xxResponseRaisesCriticalAlertWithRequestContext() throws Exception {
        AlertService alertService = mock(AlertService.class);
        HttpErrorAlertFilter filter = new HttpErrorAlertFilter(alertService);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/boom");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        doAnswer(invocation -> {
            response.setStatus(502);
            return null;
        }).when(chain).doFilter(request, response);

        filter.doFilter(request, response, chain);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> contextCaptor = ArgumentCaptor.forClass(Map.class);
        verify(alertService).raise(
                eq(AlertType.HTTP_SERVER_ERROR),
                eq(AlertSeverity.CRITICAL),
                contains("HTTP 502 on GET /api/boom"),
                eq("GET:/api/boom:502"),
                contextCaptor.capture());
        assertThat(contextCaptor.getValue())
                .containsEntry("method", "GET")
                .containsEntry("path", "/api/boom")
                .containsEntry("status", 502);
    }

    @Test
    void a4xxResponseDoesNotAlert() throws Exception {
        AlertService alertService = mock(AlertService.class);
        HttpErrorAlertFilter filter = new HttpErrorAlertFilter(alertService);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/orders");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        doAnswer(invocation -> {
            response.setStatus(400);
            return null;
        }).when(chain).doFilter(request, response);

        filter.doFilter(request, response, chain);

        verifyNoInteractions(alertService);
    }

    @Test
    void actuatorFailuresAreExcludedSoMonitoringDoesNotAlertOnItself() throws Exception {
        AlertService alertService = mock(AlertService.class);
        HttpErrorAlertFilter filter = new HttpErrorAlertFilter(alertService);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        doAnswer(invocation -> {
            response.setStatus(500);
            return null;
        }).when(chain).doFilter(request, response);

        filter.doFilter(request, response, chain);

        verifyNoInteractions(alertService);
    }

    @Test
    void aCommittedStreamingFailureDoesNotAlert() throws Exception {
        AlertService alertService = mock(AlertService.class);
        HttpErrorAlertFilter filter = new HttpErrorAlertFilter(alertService);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/dashboard/notifications/stream");
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setStatus(200);
        response.flushBuffer();
        FilterChain chain = mock(FilterChain.class);
        doThrow(new java.io.IOException("Broken pipe")).when(chain).doFilter(request, response);

        assertThatThrownBy(() -> filter.doFilter(request, response, chain))
                .isInstanceOf(java.io.IOException.class);

        verifyNoInteractions(alertService);
    }

    @Test
    void anExceptionEscapingTheChainIsAlertedThenRethrown() throws Exception {
        AlertService alertService = mock(AlertService.class);
        HttpErrorAlertFilter filter = new HttpErrorAlertFilter(alertService);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/explode");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        doThrow(new ServletException("boom")).when(chain).doFilter(request, response);

        assertThatThrownBy(() -> filter.doFilter(request, response, chain))
                .isInstanceOf(ServletException.class);

        verify(alertService).raise(
                eq(AlertType.HTTP_SERVER_ERROR),
                eq(AlertSeverity.CRITICAL),
                contains("HTTP 500 on GET /api/explode"),
                eq("GET:/api/explode:500"),
                org.mockito.ArgumentMatchers.anyMap());
    }
}
