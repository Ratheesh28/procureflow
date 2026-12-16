package com.procureflow.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import com.procureflow.entity.Department;
import com.procureflow.entity.Role;
import com.procureflow.entity.User;
import com.procureflow.repository.DepartmentRepository;
import com.procureflow.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Starts the whole application on a random port against the MySQL TEST database and talks to it over
 * real HTTP, handling the session cookie by hand. Skipped when TEST_DB_URL is not set.
 *
 * <p>Requests run on server threads, so nothing can be rolled back. Each test creates its own
 * uniquely named department and user, and afterwards deletes exactly those two rows.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}",
        "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}",
        "procureflow.seed.enabled=false"
})
class AuthenticationMySqlTests {

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DepartmentRepository departments;
    @Autowired
    private UserRepository users;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JsonMapper jsonMapper;

    private final HttpClient http = HttpClient.newHttpClient();
    private final String unique = UUID.randomUUID().toString();
    private final String email = "auth-" + unique + "@example.com";
    private final String password = "test-" + UUID.randomUUID();

    private Long departmentId;
    private Long userId;

    @BeforeEach
    void createTestRecords() {
        // Safety net: never write test data into the real database.
        assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).endsWith("_test");

        Department department = departments.save(new Department("Auth Test " + unique));
        departmentId = department.getId();
        userId = users.save(new User("Auth Test User", email, passwordEncoder.encode(password),
                Role.MANAGER, department)).getId();
    }

    @AfterEach
    void deleteOnlyTheRecordsThisTestCreated() {
        if (userId != null) {
            users.deleteById(userId);
        }
        if (departmentId != null) {
            departments.deleteById(departmentId);
        }
    }

    @Test
    void loginThenProtectedRequestThenLogoutOverRealHttp() throws Exception {
        // 1. Fetch a CSRF token. This creates a session, identified by a protected cookie.
        HttpResponse<String> first = get("/api/auth/csrf", null);
        assertThat(first.statusCode()).isEqualTo(200);
        String setCookie = sessionSetCookie(first);
        assertThat(setCookie).contains("HttpOnly").contains("SameSite=Lax");
        String anonymousSession = cookiePair(setCookie);
        String tokenBeforeLogin = token(first);

        // 2. Log in. The session ID changes.
        HttpResponse<String> login = login(anonymousSession, tokenBeforeLogin);
        assertThat(login.statusCode()).isEqualTo(200);
        String loggedInSession = cookiePair(sessionSetCookie(login));
        assertThat(loggedInSession).isNotEqualTo(anonymousSession);

        // 3. Neither the old session ID nor the old CSRF token works any more.
        assertThat(get("/api/auth/me", anonymousSession).statusCode()).isEqualTo(401);
        assertThat(logout(loggedInSession, tokenBeforeLogin).statusCode()).isEqualTo(403);

        // 4. Fetch a fresh token, then use the protected endpoint. The department comes from MySQL.
        String tokenAfterLogin = token(get("/api/auth/csrf", loggedInSession));
        HttpResponse<String> me = get("/api/auth/me", loggedInSession);
        assertThat(me.statusCode()).isEqualTo(200);
        JsonNode body = jsonMapper.readTree(me.body());
        assertThat(body.get("email").asString()).isEqualTo(email);
        assertThat(body.get("role").asString()).isEqualTo("MANAGER");
        assertThat(body.get("department").get("name").asString()).isEqualTo("Auth Test " + unique);
        assertThat(me.body()).doesNotContainIgnoringCase("password");

        // 5. Log out. The session is dead.
        assertThat(logout(loggedInSession, tokenAfterLogin).statusCode()).isEqualTo(204);
        assertThat(get("/api/auth/me", loggedInSession).statusCode()).isEqualTo(401);
    }

    private HttpRequest.Builder request(String path, String cookie) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        return cookie == null ? builder : builder.header("Cookie", cookie);
    }

    private HttpResponse<String> send(HttpRequest.Builder builder) throws Exception {
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String cookie) throws Exception {
        return send(request(path, cookie).GET());
    }

    private HttpResponse<String> login(String cookie, String csrfToken) throws Exception {
        String form = "email=" + URLEncoder.encode(email, StandardCharsets.UTF_8)
                + "&password=" + URLEncoder.encode(password, StandardCharsets.UTF_8);
        return send(request("/api/auth/login", cookie)
                .header("X-CSRF-TOKEN", csrfToken)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)));
    }

    private HttpResponse<String> logout(String cookie, String csrfToken) throws Exception {
        return send(request("/api/auth/logout", cookie)
                .header("X-CSRF-TOKEN", csrfToken)
                .POST(HttpRequest.BodyPublishers.noBody()));
    }

    private String token(HttpResponse<String> csrfResponse) throws Exception {
        return jsonMapper.readTree(csrfResponse.body()).get("token").asString();
    }

    private static String sessionSetCookie(HttpResponse<String> response) {
        return response.headers().allValues("Set-Cookie").stream()
                .filter(value -> value.startsWith("JSESSIONID="))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No session cookie in the response"));
    }

    /** "JSESSIONID=abc; Path=/; HttpOnly" becomes "JSESSIONID=abc". */
    private static String cookiePair(String setCookie) {
        return setCookie.substring(0, setCookie.indexOf(';'));
    }
}
