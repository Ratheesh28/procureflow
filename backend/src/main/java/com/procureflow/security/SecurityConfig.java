package com.procureflow.security;

import java.time.Duration;

import com.procureflow.config.WebConfig;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import tools.jackson.databind.json.JsonMapper;

/**
 * Session-based security for a JSON API.
 *
 * <p>CSRF protection is on by default and is deliberately left that way: every POST, including login
 * and logout, needs the token from GET /api/auth/csrf. No CORS rules are defined, so browsers only
 * allow same-origin calls.
 *
 * <p>Only the built React files, the React page routes and the readiness check are public. Everything
 * else, including every other /api path, needs a session.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity // enables @PreAuthorize on service methods
public class SecurityConfig {

    /**
     * Everything the browser loads must come from this application. No inline scripts or styles are
     * allowed; React sets element styles from script, which this policy does not restrict.
     */
    static final String CONTENT_SECURITY_POLICY = "default-src 'self'; script-src 'self'; style-src 'self'; "
            + "img-src 'self' data:; font-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'self'; "
            + "form-action 'self'; frame-ancestors 'none'";

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, ApiErrorHandler apiErrors,
            LoginRateLimiter loginLimiter, JsonMapper jsonMapper) throws Exception {
        http
                // Added to Spring Security's defaults: nosniff, frame denial, no-store and, over HTTPS, HSTS.
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(CONTENT_SECURITY_POLICY))
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                        .permissionsPolicyHeader(permissions -> permissions
                                .policy("camera=(), microphone=(), geolocation=(), payment=()")))
                // Created here, not as a bean, so it runs only inside this filter chain (after the CSRF check).
                .addFilterBefore(new LoginRateLimitFilter(loginLimiter, jsonMapper),
                        UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(requests -> requests
                        // Lets Spring Boot render its error response instead of turning it into a 401.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.GET, WebConfig.PUBLIC_FILES).permitAll()
                        .requestMatchers(HttpMethod.GET, WebConfig.PAGE_ROUTES).permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health/readiness").permitAll()
                        .anyRequest().authenticated())
                // Spring Security's own filter processes the login; there is no login controller.
                .formLogin(form -> form
                        .loginProcessingUrl("/api/auth/login")
                        .usernameParameter("email")
                        .passwordParameter("password")
                        .successHandler((request, response, authentication) -> {
                            LoginRateLimitFilter.recordSuccess(loginLimiter, request);
                            response.setStatus(HttpServletResponse.SC_OK);
                        })
                        .failureHandler(apiErrors))
                // Invalidates the session, clears the authentication and discards the CSRF token.
                .logout(logout -> logout
                        .logoutUrl("/api/auth/logout")
                        .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)))
                // A custom entry point also switches off the built-in HTML login page.
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(apiErrors)
                        .accessDeniedHandler(apiErrors))
                // A new session ID at login, so an ID known before login is worthless afterwards.
                .sessionManagement(session -> session
                        .sessionFixation(fixation -> fixation.changeSessionId()))
                .httpBasic(AbstractHttpConfigurer::disable)
                // An API should answer 401, not remember the URL and redirect back after login.
                .requestCache(AbstractHttpConfigurer::disable);
        return http.build();
    }

    @Bean
    LoginRateLimiter loginRateLimiter(
            @Value("${procureflow.login.max-attempts-per-account:5}") int maxPerAccount,
            @Value("${procureflow.login.max-attempts-per-client:30}") int maxPerClient,
            @Value("${procureflow.login.window:15m}") Duration window,
            @Value("${procureflow.login.max-tracked:10000}") int maxTracked) {
        return new LoginRateLimiter(maxPerAccount, maxPerClient, window, maxTracked);
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new LengthLimitedBCryptPasswordEncoder();
    }
}
