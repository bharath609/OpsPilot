package com.opspilot.app.config;

import tools.jackson.databind.ObjectMapper;
import com.opspilot.app.security.ApiAccessDeniedHandler;
import com.opspilot.app.security.ApiAuthenticationEntryPoint;
import com.opspilot.app.security.ClientIpResolver;
import com.opspilot.app.security.IdempotencyFilter;
import com.opspilot.app.security.InMemoryRateLimitStore;
import com.opspilot.app.security.JwtAuthenticationFilter;
import com.opspilot.app.security.JwtService;
import com.opspilot.app.security.LoginRateLimitFilter;
import com.opspilot.app.security.RateLimitStore;
import com.opspilot.app.security.RedisRateLimitStore;
import com.opspilot.common.idempotency.IdempotencyRepository;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.time.Clock;
import java.util.Arrays;
import java.util.List;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   JwtAuthenticationFilter jwtAuthenticationFilter,
                                                   LoginRateLimitFilter loginRateLimitFilter,
                                                   IdempotencyFilter idempotencyFilter,
                                                   ObjectMapper objectMapper) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .cors(Customizer.withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/v1/auth/login", "/api/v1/auth/refresh",
                                "/api/v1/auth/logout", "/api/v1/auth/csrf",
                                "/api/v1/auth/mfa/verify", "/api/v1/auth/mfa/enroll/start",
                                "/api/v1/auth/mfa/enroll/complete").permitAll()
                        .requestMatchers("/api/v1/auth/oidc/config", "/api/v1/auth/oidc/start",
                                "/api/v1/auth/oidc/callback", "/api/v1/auth/oidc/exchange")
                        .permitAll()
                        .requestMatchers("/api/v1/auth/**").authenticated()
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info",
                                "/actuator/prometheus").permitAll()
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/public/**").permitAll()
                        .requestMatchers("/", "/index.html", "/favicon.ico", "/assets/**",
                                "/login", "/dashboard", "/tickets/**", "/catalog", "/sla",
                                "/changes", "/knowledge", "/audit", "/admin", "/security", "/notifications")
                        .permitAll()
                        .requestMatchers("/error").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(new ApiAuthenticationEntryPoint(objectMapper))
                        .accessDeniedHandler(new ApiAccessDeniedHandler(objectMapper)))
                .headers(headers -> headers
                        .frameOptions(frame -> frame.deny())
                        .contentTypeOptions(Customizer.withDefaults())
                        .referrerPolicy(referrer -> referrer.policy(
                                ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .httpStrictTransportSecurity(hsts -> hsts
                                .includeSubDomains(true)
                                .maxAgeInSeconds(31536000))
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
                                        + "img-src 'self' data:; font-src 'self' data:; connect-src 'self'; "
                                        + "frame-ancestors 'none'; base-uri 'self'; form-action 'self'; "
                                        + "object-src 'none'"))
                        .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy",
                                "camera=(), microphone=(), geolocation=(), payment=(), usb=()")))
                .addFilterBefore(loginRateLimitFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(idempotencyFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    public JwtAuthenticationFilter jwtAuthenticationFilter(JwtService jwtService) {
        return new JwtAuthenticationFilter(jwtService);
    }

    @Bean
    public LoginRateLimitFilter loginRateLimitFilter(
            ObjectMapper objectMapper, MeterRegistry meterRegistry, ClientIpResolver clientIpResolver,
            RateLimitStore rateLimitStore, Clock clock,
            @Value("${opspilot.auth.rate-limit.login-per-minute:10}") int loginLimit,
            @Value("${opspilot.auth.rate-limit.refresh-per-minute:30}") int refreshLimit,
            @Value("${opspilot.auth.rate-limit.mfa-per-minute:10}") int mfaLimit,
            @Value("${opspilot.auth.rate-limit.oidc-per-minute:20}") int oidcLimit) {
        return new LoginRateLimitFilter(objectMapper, meterRegistry, clientIpResolver, rateLimitStore,
                clock, loginLimit, refreshLimit, mfaLimit, oidcLimit);
    }

    @Bean
    @ConditionalOnProperty(name = "opspilot.auth.rate-limit.store", havingValue = "redis")
    public RateLimitStore redisRateLimitStore(StringRedisTemplate redis, MeterRegistry meterRegistry,
                                              Clock clock,
                                              @Value("${opspilot.auth.rate-limit.redis-prefix:opspilot:auth:rate}")
                                              String prefix) {
        return new RedisRateLimitStore(redis, meterRegistry, clock, prefix);
    }

    @Bean
    @ConditionalOnProperty(name = "opspilot.auth.rate-limit.store", havingValue = "memory",
            matchIfMissing = true)
    public RateLimitStore inMemoryRateLimitStore(Clock clock) {
        return new InMemoryRateLimitStore(clock);
    }

    @Bean
    public IdempotencyFilter idempotencyFilter(IdempotencyRepository repository, ObjectMapper objectMapper) {
        return new IdempotencyFilter(repository, objectMapper);
    }

    /** Prevent Boot from also registering these as global servlet filters. */
    @Bean
    public FilterRegistrationBean<JwtAuthenticationFilter> disableJwtRegistration(
            JwtAuthenticationFilter filter) {
        FilterRegistrationBean<JwtAuthenticationFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<IdempotencyFilter> disableIdempotencyRegistration(IdempotencyFilter filter) {
        FilterRegistrationBean<IdempotencyFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<LoginRateLimitFilter> disableRateLimitRegistration(
            LoginRateLimitFilter filter) {
        FilterRegistrationBean<LoginRateLimitFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(
            @Value("${opspilot.web.allowed-origins:http://localhost:5173,http://localhost:8080}")
            String allowedOrigins) {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(Arrays.stream(allowedOrigins.split(",")).map(String::trim).toList());
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of(HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE,
                "Idempotency-Key", "If-Match", "X-Correlation-ID", "X-CSRF-Token"));
        configuration.setExposedHeaders(List.of("X-Correlation-ID", "ETag", "Idempotent-Replayed"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        return source;
    }
}
