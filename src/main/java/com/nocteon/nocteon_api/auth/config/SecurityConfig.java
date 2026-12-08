package com.nocteon.nocteon_api.auth.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;

import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.web.cors.CorsConfigurationSource;

import com.nocteon.nocteon_api.auth.oauth2.CookieOAuth2AuthorizationRequestRepository;
import com.nocteon.nocteon_api.auth.oauth2.CustomOAuth2UserService;
import com.nocteon.nocteon_api.auth.oauth2.OAuth2FailureHandler;
import com.nocteon.nocteon_api.auth.oauth2.OAuth2SuccessHandler;
import com.nocteon.nocteon_api.auth.security.JwtAuthFilter;
import com.nocteon.nocteon_api.auth.security.RestAccessDeniedHandler;
import com.nocteon.nocteon_api.auth.security.RestAuthenticationEntryPoint;
import com.nocteon.nocteon_api.common.filter.RateLimitFilter;
import com.nocteon.nocteon_api.common.filter.UserActivityTrackingFilter;
import com.nocteon.nocteon_api.common.ratelimit.RateLimiterService;

import lombok.RequiredArgsConstructor;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

        private final JwtAuthFilter jwtAuthFilter;
        private final CustomOAuth2UserService customOAuth2UserService;
        private final OAuth2SuccessHandler oAuth2SuccessHandler;
        private final OAuth2FailureHandler oAuth2FailureHandler;
        private final CorsConfigurationSource corsConfigurationSource;
        private final RateLimiterService rateLimiterService;
        private final RestAuthenticationEntryPoint restAuthenticationEntryPoint;
        private final RestAccessDeniedHandler restAccessDeniedHandler;
        private final UserActivityTrackingFilter userActivityTrackingFilter;
        private final CookieOAuth2AuthorizationRequestRepository cookieOAuth2AuthorizationRequestRepository;
        private final com.nocteon.nocteon_api.common.util.ClientIpResolver clientIpResolver;

        /**
         * Read-only endpoints a storefront visitor may call without a token.
         *
         * <p>Named and package-visible rather than inline in the filter chain because this list has
         * to agree with what the controllers actually map, and nothing in Java enforces that. Three
         * of the entries were wrong at one point — {@code /api/roast-profiles} against a controller
         * mapping {@code /api/roast-levels}, a missing journal, and the roast-level catch-all —
         * and each one is a 401 for the storefront that only shows up in a browser.
         *
         * <p>{@link com.nocteon.nocteon_api.auth.AuthorizationConfigTest} reads this array and
         * asserts that every public controller mapping is covered, so a rename on either side now
         * fails the build instead of production.
         */
        public static final String[] PUBLIC_READ_PATHS = {
                        "/api/categories",
                        "/api/categories/**",
                        "/api/origins",
                        "/api/origins/**",
                        "/api/farms",
                        "/api/farms/**",
                        "/api/roast-levels",
                        "/api/roast-levels/**",
                        "/api/processing-methods",
                        "/api/processing-methods/**",
                        "/api/coffee-varieties",
                        "/api/coffee-varieties/**",
                        "/api/tasting-notes",
                        "/api/tasting-notes/**",
                        "/api/brewing-methods",
                        "/api/brewing-methods/**",
                        "/api/pairings",
                        "/api/pairings/**",
                        // Public journal. JournalController maps /journal and /journal/{slug}, and
                        // neither was listed here, so the storefront's blog returned 401.
                        "/api/journal",
                        "/api/journal/**",
                        "/api/products",
                        "/api/products/**",
                        "/api/settings" };

        @Bean
        public RateLimitFilter rateLimitFilter() {
                return new RateLimitFilter(rateLimiterService, clientIpResolver);
        }

        @Bean
        public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
                http
                                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                                .csrf(AbstractHttpConfigurer::disable)
                                // Browser-facing hardening. The API itself returns JSON, but
                                // the same chain also serves the OAuth2 redirect and Swagger
                                // UI, and a deployment may put a browser origin behind it. The
                                // CSP keeps same-origin assets and inline styles/scripts (the
                                // Angular bundle and Swagger UI need both) while forbidding
                                // framing, plugins and cross-origin form posts. HSTS is only
                                // emitted for requests Tomcat marks secure; Render terminates
                                // TLS and server.forward-headers-strategy=native supplies that.
                                .headers(headers -> {
                                        headers.contentSecurityPolicy(csp -> csp.policyDirectives(
                                                        "default-src 'self'; "
                                                                        + "base-uri 'self'; "
                                                                        + "object-src 'none'; "
                                                                        + "frame-ancestors 'none'; "
                                                                        + "form-action 'self'; "
                                                                        + "img-src 'self' data:; "
                                                                        + "font-src 'self' data:; "
                                                                        + "style-src 'self' 'unsafe-inline'; "
                                                                        + "script-src 'self' 'unsafe-inline'; "
                                                                        + "connect-src 'self'"));
                                        headers.referrerPolicy(referrer -> referrer
                                                        .policy(ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN));
                                        headers.permissionsPolicy(permissions -> permissions
                                                        .policy("camera=(), geolocation=(), microphone=(), payment=(), usb=()"));
                                        headers.httpStrictTransportSecurity(hsts -> hsts
                                                        .maxAgeInSeconds(31_536_000)
                                                        .includeSubDomains(true)
                                                        .preload(false));
                                        headers.frameOptions(frame -> frame.deny());
                                        headers.contentTypeOptions(Customizer.withDefaults());
                                })
                                .sessionManagement(session -> session
                                                .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                                .exceptionHandling(exceptions -> exceptions
                                                .authenticationEntryPoint(restAuthenticationEntryPoint)
                                                .accessDeniedHandler(restAccessDeniedHandler))
                                .authorizeHttpRequests(auth -> auth
                                                .requestMatchers(
                                                                "/api/auth/**",
                                                                "/oauth2/**",
                                                                "/login/oauth2/**",
                                                                "/actuator/health",
                                                                "/actuator/health/**",
                                                                "/actuator/info")
                                                .permitAll()
                                                // API exploration is a development tool, not a
                                                // public surface: it publishes every path and
                                                // request schema, and tryItOut is enabled. The
                                                // prod profile disables springdoc; this rule keeps
                                                // a non-prod deployment from serving it anonymously.
                                                .requestMatchers(
                                                                "/v3/api-docs/**",
                                                                "/swagger-ui/**",
                                                                "/swagger-ui.html")
                                                .hasAuthority("audit:read")
                                                // Metrics expose the JVM, connection-pool and
                                                // database internals. They used to fall through to
                                                // anyRequest().authenticated(), so a CUSTOMER token
                                                // read the whole inventory. Only the staff roles
                                                // that hold audit:read (ADMIN, MODERATOR) may.
                                                .requestMatchers("/actuator/**")
                                                .hasAuthority("audit:read")
                                                .requestMatchers(HttpMethod.GET, PUBLIC_READ_PATHS)
                                                .permitAll()
                                                .requestMatchers(HttpMethod.POST,
                                                                "/api/orders/payment/webhook")
                                                .permitAll()
                                                // The coffee assistant, public by design: there is no
                                                // authenticated principal in that flow, and it holds no
                                                // tool that can reach a cart, an order or any other
                                                // account data. Permitted for every method because the
                                                // widget posts a turn, then reads and clears history.
                                                // /api/dashboard/** stays authenticated below.
                                                .requestMatchers(
                                                                "/api/ai/chat",
                                                                "/api/ai/chat/**")
                                                .permitAll()
                                                .requestMatchers(HttpMethod.POST,
                                                                "/api/newsletter/subscribe")
                                                .permitAll()
                                                .requestMatchers(HttpMethod.POST,
                                                                "/api/contact")
                                                .permitAll()
                                                .requestMatchers(HttpMethod.GET,
                                                                "/api/newsletter/unsubscribe")
                                                .permitAll()
                                                // The invoice is the one dashboard route a
                                                // customer legitimately reaches: OrderInvoiceService
                                                // scopes it by ownership and answers 404 for someone
                                                // else's order. It must stay ahead of the dashboard
                                                // authority rule; the method-level order:read still
                                                // applies.
                                                .requestMatchers(HttpMethod.GET,
                                                                "/api/dashboard/orders/*/invoice")
                                                .authenticated()
                                                // The dashboard is a staff surface. Every route needs
                                                // the dashboard gate IN ADDITION to its own authority
                                                // (order:read, review:read, ...). Several of those
                                                // per-endpoint authorities — order:read above all —
                                                // are also held by CUSTOMER, so without this gate a
                                                // customer token reaches the whole admin order API.
                                                .requestMatchers("/api/dashboard/**")
                                                .hasAuthority("dashboard:read")
                                                .anyRequest().authenticated())
                                .oauth2Login(oauth2 -> oauth2
                                                .authorizationEndpoint(authorization -> authorization
                                                                .authorizationRequestRepository(
                                                                                cookieOAuth2AuthorizationRequestRepository))
                                                .userInfoEndpoint(userInfo -> userInfo
                                                                .userService(customOAuth2UserService))
                                                .successHandler(oAuth2SuccessHandler)
                                                .failureHandler(oAuth2FailureHandler))

                                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
                                .addFilterAfter(rateLimitFilter(), JwtAuthFilter.class)
                                .addFilterAfter(userActivityTrackingFilter, RateLimitFilter.class);
                return http.build();
        }
}