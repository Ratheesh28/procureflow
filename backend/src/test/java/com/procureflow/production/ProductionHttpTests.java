package com.procureflow.production;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

import javax.sql.DataSource;

import com.procureflow.config.WebConfig;
import com.procureflow.controller.AuthController;
import com.procureflow.entity.Department;
import com.procureflow.entity.Role;
import com.procureflow.entity.User;
import com.procureflow.repository.UserRepository;
import com.procureflow.security.ApiErrorHandler;
import com.procureflow.security.AppUserDetailsService;
import com.procureflow.security.LoginRateLimiter;
import com.procureflow.security.SecurityConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Real HTTP requests to a real embedded server running with the production profile. Only the database
 * is replaced by mocks, so no MySQL is needed. Requests come from 127.0.0.1, which Tomcat treats like
 * the platform's proxy, so the X-Real-IP and X-Forwarded-Proto headers below are read.
 */
@SpringBootTest(classes = ProductionHttpTests.App.class, webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = { "spring.datasource.url=jdbc:mysql://unused.invalid/unused", "spring.datasource.username=unused",
                "spring.datasource.password=unused" })
@ActiveProfiles("prod")
class ProductionHttpTests {

    @SpringBootConfiguration
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
            "org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration" })
    @Import({ SecurityConfig.class, ApiErrorHandler.class, AppUserDetailsService.class, AuthController.class,
            WebConfig.class })
    static class App {
        @Bean
        DataSource dataSource() {
            return mock(DataSource.class);
        }

        @Bean
        UserRepository userRepository() {
            return mock(UserRepository.class);
        }
    }

    private static final String EMAIL = "manager@example.com";

    private final String password = "test-" + UUID.randomUUID();
    private final HttpClient http = HttpClient.newHttpClient();

    @Autowired
    private Environment environment;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private UserRepository users;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private LoginRateLimiter limiter;

    @BeforeEach
    void setUp() {
        limiter.clear();
        reset(users, dataSource);
        given(users.findWithDepartmentByEmail(anyString())).willReturn(Optional.empty());
        Department department = new Department("IT");
        ReflectionTestUtils.setField(department, "id", 10L);
        User user = new User("Test User", EMAIL, passwordEncoder.encode(password), Role.MANAGER, department);
        ReflectionTestUtils.setField(user, "id", 1L);
        given(users.findWithDepartmentByEmail(EMAIL)).willReturn(Optional.of(user));
    }

    // --- The React build ---

    @Test
    void pagesOfTheAppAreServedWithoutSignInAndNeverCached() throws Exception {
        for (String page : new String[] { "/", "/login", "/dashboard", "/requests", "/requests/new", "/requests/7",
                "/requests/7/edit", "/approvals", "/budgets", "/budget-history" }) {
            HttpResponse<String> response = get(page);

            assertThat(response.statusCode()).as(page).isEqualTo(200);
            assertThat(response.body()).as(page).contains("procureflow-test-shell");
            assertThat(response.headers().firstValue("Cache-Control").orElse("")).as(page).contains("no-store");
        }
    }

    @Test
    void hashedAssetsMayBeCachedForAYear() throws Exception {
        HttpResponse<String> response = get("/assets/app-test.js");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control"))
                .hasValue("max-age=31536000, public, immutable");
    }

    @Test
    void missingThingsAreNotAnsweredWithTheApp() throws Exception {
        HttpResponse<String> asset = get("/assets/missing-0000.js");
        assertThat(asset.statusCode()).isEqualTo(404);
        assertThat(asset.body()).doesNotContain("procureflow-test-shell").doesNotContain("Exception");

        for (String path : new String[] { "/api/no-such-endpoint", "/api/requests", "/actuator", "/actuator/env",
                "/actuator/health", "/requests/abc", "/no-such-page" }) {
            HttpResponse<String> response = get(path);

            assertThat(response.statusCode()).as(path).isEqualTo(401);
            assertThat(response.body()).as(path).isEqualTo("{\"status\":401,\"message\":\"Authentication required\"}");
        }
    }

    // --- Headers and cookie ---

    @Test
    void securityHeadersAreSentAndHstsOnlyOverHttps() throws Exception {
        HttpResponse<String> plain = get("/login");
        assertThat(plain.headers().firstValue("Content-Security-Policy").orElse(""))
                .contains("default-src 'self'", "script-src 'self';", "style-src 'self';", "frame-ancestors 'none'")
                .doesNotContain("unsafe-inline").doesNotContain("unsafe-eval");
        assertThat(plain.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
        assertThat(plain.headers().firstValue("X-Frame-Options")).hasValue("DENY");
        assertThat(plain.headers().firstValue("Referrer-Policy")).hasValue("no-referrer");
        assertThat(plain.headers().firstValue("Permissions-Policy").orElse("")).contains("camera=()");
        assertThat(plain.headers().firstValue("Strict-Transport-Security")).isEmpty();

        HttpResponse<String> secure = send(request("/login").header("X-Forwarded-Proto", "https").build());
        assertThat(secure.headers().firstValue("Strict-Transport-Security").orElse("")).contains("max-age=31536000");
    }

    @Test
    void sessionCookieIsSecureHttpOnlySameSiteAndHostOnly() throws Exception {
        String cookie = get("/api/auth/csrf").headers().firstValue("Set-Cookie").orElse("");

        assertThat(cookie).startsWith("JSESSIONID=").contains("Secure", "HttpOnly", "SameSite=Lax")
                .doesNotContain("Domain=");
    }

    // --- Sign-in ---

    @Test
    void signInReplacesTheSessionAndSignOutEndsIt() throws Exception {
        Browser browser = new Browser("203.0.113.10");
        browser.fetchCsrf();
        String anonymous = browser.cookie;

        assertThat(browser.login(EMAIL, password).statusCode()).isEqualTo(200);
        assertThat(browser.cookie).isNotEqualTo(anonymous);
        HttpResponse<String> me = browser.send("GET", "/api/auth/me", null);
        assertThat(me.statusCode()).isEqualTo(200);
        assertThat(me.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(me.body()).doesNotContain("password");

        browser.fetchCsrf();
        assertThat(browser.send("POST", "/api/auth/logout", "").statusCode()).isEqualTo(204);
        assertThat(browser.send("GET", "/api/auth/me", null).statusCode()).isEqualTo(401);
    }

    @Test
    void repeatedFailuresAreAnswered429WithRetryAfterWhetherOrNotTheAccountExists() throws Exception {
        for (String email : new String[] { EMAIL, "nobody@example.com" }) {
            Browser browser = new Browser("203.0.113.20");
            browser.fetchCsrf();
            for (int i = 0; i < 5; i++) {
                assertThat(browser.login(email, "wrong").statusCode()).as(email).isEqualTo(401);
            }
            HttpResponse<String> refused = browser.login(" " + email.toUpperCase() + " ", "wrong");

            assertThat(refused.statusCode()).as(email).isEqualTo(429);
            assertThat(Long.parseLong(refused.headers().firstValue("Retry-After").orElse("0"))).isBetween(890L, 900L);
            assertThat(refused.body()).isEqualTo(
                    "{\"status\":429,\"message\":\"Too many sign-in attempts. Try again in 15 minutes.\"}");
        }
    }

    @Test
    void theLimitFollowsTheAddressSentByTheProxy() throws Exception {
        Browser blocked = new Browser("203.0.113.30");
        blocked.fetchCsrf();
        for (int i = 0; i < 5; i++) {
            blocked.login(EMAIL, "wrong");
        }
        assertThat(blocked.login(EMAIL, password).statusCode()).isEqualTo(429);

        Browser owner = new Browser("203.0.113.31");
        owner.fetchCsrf();
        assertThat(owner.login(EMAIL, password).statusCode()).isEqualTo(200);
    }

    @Test
    void correctPasswordsNeverUseUpTheLimit() throws Exception {
        for (int i = 0; i < 40; i++) {
            Browser browser = new Browser("203.0.113.40");
            browser.fetchCsrf();
            assertThat(browser.login(EMAIL, password).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void aRequestWithoutACsrfTokenIsRefusedBeforeItIsCounted() throws Exception {
        Browser browser = new Browser("203.0.113.50");
        browser.fetchCsrf();
        String token = browser.token;
        browser.token = "not-the-token";
        for (int i = 0; i < 8; i++) {
            assertThat(browser.login(EMAIL, "wrong").statusCode()).isEqualTo(403);
        }
        browser.token = token;

        assertThat(browser.login(EMAIL, password).statusCode()).isEqualTo(200);
    }

    // --- Health ---

    @Test
    void readinessIsUpOnlyWhileTheDatabaseAnswers() throws Exception {
        Connection connection = mock(Connection.class, Answers.RETURNS_DEEP_STUBS);
        given(connection.isValid(anyInt())).willReturn(true);
        given(connection.getMetaData().getDatabaseProductName()).willReturn("MySQL");
        given(dataSource.getConnection()).willReturn(connection);

        HttpResponse<String> up = get("/actuator/health/readiness");
        assertThat(up.statusCode()).isEqualTo(200);
        assertThat(up.body()).isEqualTo("{\"status\":\"UP\"}");

        reset(dataSource);
        given(dataSource.getConnection()).willThrow(new SQLException("secret-host refused the connection"));

        HttpResponse<String> down = get("/actuator/health/readiness");
        assertThat(down.statusCode()).isEqualTo(503);
        assertThat(down.body()).isEqualTo("{\"status\":\"DOWN\"}");
    }

    // --- helpers ---

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + environment.getProperty("local.server.port") + path));
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return send(request(path).build());
    }

    private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    /** Keeps the session cookie and CSRF token, and reaches the server "through the proxy" from one address. */
    private final class Browser {
        private final String address;
        private String cookie = "";
        private String token = "";

        private Browser(String address) {
            this.address = address;
        }

        private void fetchCsrf() throws IOException, InterruptedException {
            HttpResponse<String> response = send("GET", "/api/auth/csrf", null);
            token = response.body().replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
        }

        private HttpResponse<String> login(String email, String secret) throws IOException, InterruptedException {
            return send("POST", "/api/auth/login", "email=" + URLEncoder.encode(email, StandardCharsets.UTF_8)
                    + "&password=" + URLEncoder.encode(secret, StandardCharsets.UTF_8));
        }

        private HttpResponse<String> send(String method, String path, String form)
                throws IOException, InterruptedException {
            HttpRequest.Builder builder = request(path)
                    .header("X-Real-IP", address)
                    .header("X-Forwarded-Proto", "https")
                    .method(method, form == null ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofString(form));
            if (!cookie.isEmpty()) {
                builder.header("Cookie", cookie);
            }
            if (form != null) {
                builder.header("Content-Type", "application/x-www-form-urlencoded").header("X-CSRF-TOKEN", token);
            }
            HttpResponse<String> response = ProductionHttpTests.this.send(builder.build());
            response.headers().firstValue("Set-Cookie")
                    .ifPresent(header -> cookie = header.substring(0, header.indexOf(';')));
            return response;
        }
    }
}
