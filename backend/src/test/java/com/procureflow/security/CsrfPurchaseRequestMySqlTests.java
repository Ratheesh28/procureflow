package com.procureflow.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import com.procureflow.entity.Department;
import com.procureflow.entity.DepartmentBudget;
import com.procureflow.entity.Role;
import com.procureflow.entity.User;
import com.procureflow.repository.DepartmentBudgetRepository;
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
import tools.jackson.databind.json.JsonMapper;

/**
 * Real HTTP against the whole application and the MySQL TEST database (skipped without TEST_DB_URL):
 * a logged-in user whose session has already used a valid CSRF token is still refused when a later
 * change carries no token, and the refusal changes nothing in the database.
 *
 * <p>This is the situation an API script got wrong once (Windows PowerShell 5.1 re-sent an old header by
 * itself, so a request meant to have no token succeeded). Here the token is left out explicitly.
 *
 * <p>Creates its own department, budget and user and deletes only those and their requests.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}",
        "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}",
        "procureflow.seed.enabled=false"
})
class CsrfPurchaseRequestMySqlTests {

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DepartmentRepository departments;
    @Autowired
    private DepartmentBudgetRepository budgets;
    @Autowired
    private UserRepository users;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JsonMapper jsonMapper;

    private final HttpClient http = HttpClient.newHttpClient();
    private final String unique = UUID.randomUUID().toString();
    private final String email = "csrf-" + unique + "@example.com";
    private final String password = "test-" + UUID.randomUUID();

    private Long departmentId;
    private Long budgetId;
    private Long userId;
    private Long requestId;

    @BeforeEach
    void createTestRecords() {
        // Safety net: never write test data into the real database.
        assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).endsWith("_test");

        Department department = departments.save(new Department("Csrf Test " + unique));
        departmentId = department.getId();
        budgetId = budgets.save(new DepartmentBudget(department, new BigDecimal("50000.00"))).getId();
        userId = users.save(new User("Csrf Test User", email, passwordEncoder.encode(password),
                Role.EMPLOYEE, department)).getId();
    }

    @AfterEach
    void deleteOnlyTheRecordsThisTestCreated() {
        if (requestId != null) {
            jdbc.update("DELETE FROM approval_history WHERE purchase_request_id = ?", requestId);
            jdbc.update("DELETE FROM purchase_request_items WHERE purchase_request_id = ?", requestId);
            jdbc.update("DELETE FROM purchase_requests WHERE id = ?", requestId);
        }
        if (userId != null) {
            jdbc.update("DELETE FROM users WHERE id = ?", userId);
        }
        if (budgetId != null) {
            jdbc.update("DELETE FROM department_budgets WHERE id = ?", budgetId);
        }
        if (departmentId != null) {
            jdbc.update("DELETE FROM departments WHERE id = ?", departmentId);
        }
    }

    @Test
    void aLoggedInSubmitWithoutACsrfTokenIsRefusedAndChangesNothing() throws Exception {
        // Log in the way a browser would, then use a valid token once so the session has history with it.
        String anonymous = cookiePair(sessionSetCookie(get("/api/auth/csrf", null)));
        String loginToken = token(get("/api/auth/csrf", anonymous));
        HttpResponse<String> login = send(request("/api/auth/login", anonymous)
                .header("X-CSRF-TOKEN", loginToken)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("email=" + URLEncoder.encode(email, StandardCharsets.UTF_8)
                        + "&password=" + URLEncoder.encode(password, StandardCharsets.UTF_8))));
        assertThat(login.statusCode()).isEqualTo(200);
        String session = cookiePair(sessionSetCookie(login));
        String token = token(get("/api/auth/csrf", session));

        HttpResponse<String> created = send(request("/api/requests", session)
                .header("X-CSRF-TOKEN", token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"title\":\"Csrf test\",\"justification\":\"Reason\","
                        + "\"items\":[{\"itemName\":\"Pen\",\"quantity\":1,\"unitPrice\":100.00}]}")));
        assertThat(created.statusCode()).isEqualTo(201);
        requestId = jsonMapper.readTree(created.body()).get("id").asLong();

        // The attempt: same logged-in session cookie, no token in the header, the URL or the body.
        HttpResponse<String> refused = send(request("/api/requests/" + requestId + "/submit", session)
                .POST(HttpRequest.BodyPublishers.noBody()));
        assertThat(refused.statusCode()).isEqualTo(403);
        assertThat(refused.body()).doesNotContain(token);

        // A token in the wrong place is not accepted either: Spring reads only the header or a _csrf field.
        HttpResponse<String> wrongPlace = send(request("/api/requests/" + requestId + "/submit?token=" + token, session)
                .header("X-Csrf-Token-Wrong-Name", token)
                .POST(HttpRequest.BodyPublishers.noBody()));
        assertThat(wrongPlace.statusCode()).isEqualTo(403);

        // Nothing changed.
        assertThat(jdbc.queryForObject("SELECT status FROM purchase_requests WHERE id = ?", String.class, requestId))
                .isEqualTo("DRAFT");
        assertThat(jdbc.queryForObject("SELECT submitted_at IS NULL FROM purchase_requests WHERE id = ?",
                Boolean.class, requestId)).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM approval_history WHERE purchase_request_id = ?",
                Integer.class, requestId)).isZero();

        // The same request with the token succeeds, once, so the refusal was about the token and nothing else.
        HttpResponse<String> accepted = send(request("/api/requests/" + requestId + "/submit", session)
                .header("X-CSRF-TOKEN", token)
                .POST(HttpRequest.BodyPublishers.noBody()));
        assertThat(accepted.statusCode()).isEqualTo(200);
        assertThat(jsonMapper.readTree(accepted.body()).get("status").asString()).isEqualTo("PENDING_MANAGER");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM approval_history WHERE purchase_request_id = ? "
                + "AND action = 'SUBMIT'", Integer.class, requestId)).isEqualTo(1);

        HttpResponse<String> repeated = send(request("/api/requests/" + requestId + "/submit", session)
                .header("X-CSRF-TOKEN", token)
                .POST(HttpRequest.BodyPublishers.noBody()));
        assertThat(repeated.statusCode()).isEqualTo(409);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM approval_history WHERE purchase_request_id = ?",
                Integer.class, requestId)).isEqualTo(1);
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
