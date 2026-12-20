package com.nocteon.nocteon_api.auth.security;

import java.io.IOException;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.repository.UserRepository;
import com.nocteon.nocteon_api.common.redis.TokenBlacklistService;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final UserRepository userRepository;
    private final TokenBlacklistService tokenBlacklistService;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String authHeader = request.getHeader("Authorization");

        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            filterChain.doFilter(request, response);
            return;
        }

        String token = authHeader.substring(7);

        if (!jwtService.isTokenValid(token)) {
            filterChain.doFilter(request, response);
            return;
        }
        boolean blacklisted;
        try {
            blacklisted = tokenBlacklistService.isBlacklisted(token);
        } catch (RuntimeException e) {
            if (request.getRequestURI().startsWith("/api/ai/chat")) {
                // Chat authentication is optional. If the revocation store is unreachable, degrade
                // the request to guest instead of failing chat with a 500; guest chat cannot see
                // orders or a server cart, so this does not expose account data.
                log.warn("Token blacklist unavailable; treating chat request as guest: {}", e.getMessage());
                filterChain.doFilter(request, response);
                return;
            }
            throw e;
        }
        if (blacklisted) {
            filterChain.doFilter(request, response);
            return;
        }
        Long userId = jwtService.extractUserId(token);

        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            User user = userRepository.findById(userId).orElse(null);

            if (user != null && user.isEnabled() && user.isActive() && !user.isLocked()) {
                int tokenVersion = jwtService.extractTokenVersion(token);
                if (tokenVersion != user.getTokenVersion()) {
                    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                    response.setContentType("application/json");
                    response.getWriter().write("{\"success\":false,\"message\":\"TOKEN_STALE\"}");
                    return;
                }

                int tokenAuthVersion = jwtService.extractAuthVersion(token);
                if (tokenAuthVersion != user.getAuthVersion()) {
                    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                    response.setContentType("application/json");
                    response.getWriter().write("{\"success\":false,\"message\":\"TOKEN_STALE\"}");
                    return;
                }

                UserPrincipal userPrincipal = UserPrincipal.create(user);

                UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(
                        userPrincipal,
                        null,
                        userPrincipal.getAuthorities());

                authToken.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                SecurityContextHolder.getContext().setAuthentication(authToken);
            }
        }

        filterChain.doFilter(request, response);
    }
}