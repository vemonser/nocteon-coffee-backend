package com.nocteon.nocteon_api.auth.security;

import java.io.IOException;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import com.nocteon.nocteon_api.common.dto.ApiResponse;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.ObjectMapper;

/**
 * Answers an authenticated-but-unauthorized request with a JSON 403.
 *
 * <p>The filter chain's authorization rules are checked before the controller, so their
 * denial is not the {@code @RestControllerAdvice} exception path — it goes through
 * Spring Security's {@link AccessDeniedHandler}. The default handler calls
 * {@code sendError(403)}, which dispatches to {@code /error}; that internal dispatch is
 * not authenticated and used to surface as a 401 for a request that was in fact
 * authenticated and merely lacked an authority. Writing the response here keeps the
 * status honest (and keeps it a 403 for an SSE client, which cannot render the error
 * page).
 */
@Component
@RequiredArgsConstructor
public class RestAccessDeniedHandler implements AccessDeniedHandler {

    private final ObjectMapper objectMapper;

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
            AccessDeniedException accessDeniedException) throws IOException {

        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType("application/json;charset=UTF-8");
        ApiResponse<Void> body = ApiResponse.error("Access denied.", null, "FORBIDDEN", null);
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
