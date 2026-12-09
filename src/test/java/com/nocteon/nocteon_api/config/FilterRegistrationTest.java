package com.nocteon.nocteon_api.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.auth.security.JwtAuthFilter;
import com.nocteon.nocteon_api.common.filter.RateLimitFilter;
import com.nocteon.nocteon_api.common.filter.UserActivityTrackingFilter;
import com.nocteon.nocteon_api.support.TestJwtKeys;

@SpringBootTest(
        classes = NocteonApiApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class FilterRegistrationTest {

    @Autowired
    private FilterRegistrationBean<JwtAuthFilter> jwtAuthFilter;
    @Autowired
    private FilterRegistrationBean<RateLimitFilter> rateLimitFilter;
    @Autowired
    private FilterRegistrationBean<UserActivityTrackingFilter> userActivityFilter;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Test
    void theChainFiltersAreNotAlsoRegisteredAsServletFilters() {
        assertThat(jwtAuthFilter.isEnabled()).isFalse();
        assertThat(rateLimitFilter.isEnabled()).isFalse();
        assertThat(userActivityFilter.isEnabled()).isFalse();
    }
}
