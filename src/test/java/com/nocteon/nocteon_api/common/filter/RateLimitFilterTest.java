package com.nocteon.nocteon_api.common.filter;

import static org.assertj.core.api.Assertions.assertThat;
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

import com.nocteon.nocteon_api.common.ratelimit.RateLimiterService;
import com.nocteon.nocteon_api.common.util.ClientIpResolver;

@ExtendWith(MockitoExtension.class)
class RateLimitFilterTest {

    @Mock private RateLimiterService rateLimiterService;
    @Mock private ClientIpResolver clientIpResolver;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void redisOutageFailsOpenAndContinuesTheChain() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(rateLimiterService, clientIpResolver);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/ai/chat/stream");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        when(clientIpResolver.resolve(request)).thenReturn("1.2.3.4");
        when(rateLimiterService.tryConsumeGeneral("ip:1.2.3.4"))
                .thenThrow(new RedisConnectionFailureException("redis down"));

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void deniedRequestStillReturns429() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(rateLimiterService, clientIpResolver);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/ai/chat/stream");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        when(clientIpResolver.resolve(request)).thenReturn("1.2.3.4");
        when(rateLimiterService.tryConsumeGeneral("ip:1.2.3.4")).thenReturn(false);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(chain.getRequest()).isNull();
    }
}
