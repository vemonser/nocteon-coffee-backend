package com.nocteon.nocteon_api.common.filter;

import java.io.IOException;

import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.common.ratelimit.RateLimiterService;
import com.nocteon.nocteon_api.common.util.ClientIpResolver;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@RequiredArgsConstructor
@Slf4j
public class RateLimitFilter extends OncePerRequestFilter {

    private final RateLimiterService rateLimiterService;
    private final ClientIpResolver clientIpResolver;

    private static final String[] EXCLUDED_PATHS = {
            "/api/auth/login",
            "/api/auth/register",
            "/api/orders/payment/webhook"
    };

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String path = request.getRequestURI();

        boolean isExcluded = java.util.Arrays.stream(EXCLUDED_PATHS).anyMatch(path::startsWith);

        if (!isExcluded) {
            String identifier = extractIdentifier(request);

            boolean allowed;
            try {
                allowed = rateLimiterService.tryConsumeGeneral(identifier);
            } catch (RuntimeException e) {
                // Redis-backed buckets are a cost guard, not an availability gate. A limiter
                // outage degrades to fail-open instead of turning the site into 500s.
                log.warn("Rate limiter unavailable, allowing request through: {}", e.getMessage());
                allowed = true;
            }

            if (!allowed) {
                response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
                response.setContentType("application/json");
                response.getWriter().write(
                        "{\"success\":false,\"message\":\"Too many requests, please slow down.\"}");
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    private String extractIdentifier(HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        if (auth != null && auth.isAuthenticated()
                && auth.getPrincipal() instanceof UserPrincipal principal) {
            return "user:" + principal.getUserId();
        }

        return "ip:" + extractClientIp(request);
    }

    private String extractClientIp(HttpServletRequest request) {
        return clientIpResolver.resolve(request);
    }
}
