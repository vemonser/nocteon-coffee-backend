package com.nocteon.nocteon_api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import com.nocteon.nocteon_api.auth.repository.UserRepository;
import com.nocteon.nocteon_api.auth.security.JwtAuthFilter;
import com.nocteon.nocteon_api.auth.security.JwtService;
import com.nocteon.nocteon_api.common.redis.TokenBlacklistService;

@ExtendWith(MockitoExtension.class)
class JwtAuthFilterRedisOutageTest {

    @Mock private JwtService jwtService;
    @Mock private UserRepository userRepository;
    @Mock private TokenBlacklistService tokenBlacklistService;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private JwtAuthFilter filter() {
        return new JwtAuthFilter(jwtService, userRepository, tokenBlacklistService);
    }

    private MockHttpServletRequest request(String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.addHeader("Authorization", "Bearer token-123");
        return request;
    }

    @Test
    void redisBlacklistOutageDegradesChatRequestToGuestInsteadOfFailing() throws Exception {
        when(jwtService.isTokenValid("token-123")).thenReturn(true);
        when(tokenBlacklistService.isBlacklisted("token-123"))
                .thenThrow(new RedisConnectionFailureException("redis down"));
        MockHttpServletRequest request = request("/api/ai/chat/stream");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter().doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void redisBlacklistOutageStillFailsClosedOnNonChatEndpoints() {
        when(jwtService.isTokenValid("token-123")).thenReturn(true);
        when(tokenBlacklistService.isBlacklisted("token-123"))
                .thenThrow(new RedisConnectionFailureException("redis down"));
        MockHttpServletRequest request = request("/api/orders/me");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        assertThatThrownBy(() -> filter().doFilter(request, response, chain))
                .isInstanceOf(RedisConnectionFailureException.class);
        assertThat(chain.getRequest()).isNull();
    }
}
