package com.procureflow.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Optional;
import java.util.UUID;

import com.procureflow.controller.AuthController;
import com.procureflow.entity.Department;
import com.procureflow.entity.Role;
import com.procureflow.entity.User;
import com.procureflow.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Exercises the real security configuration through HTTP-style requests. Only the database lookup is
 * mocked, so no MySQL is needed. CSRF tokens are fetched from the real endpoint, and the session is
 * carried from request to request, as a browser would.
 */
@WebMvcTest(AuthController.class)
@Import({ SecurityConfig.class, ApiErrorHandler.class, AppUserDetailsService.class })
class AuthenticationFlowTests {

    private static final String EMAIL = "manager@example.com";
    private static final String LOGIN_FAILED = "{\"status\":401,\"message\":\"Invalid email or password\"}";

    /** Generated for each run; no password is written in the source code. */
    private final String password = "test-" + UUID.randomUUID();

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JsonMapper jsonMapper;
    @MockitoBean
    private UserRepository users;

    private String passwordHash;

    @BeforeEach
    void setUp() {
        passwordHash = passwordEncoder.encode(password);
        given(users.findWithDepartmentByEmail(anyString())).willReturn(Optional.empty());
        givenUser(EMAIL, Role.MANAGER, true, passwordHash);
    }

    // --- Login ---

    @Test
    void validLoginStartsASessionThatLaterRequestsCanUse() throws Exception {
        MockHttpSession session = new MockHttpSession();

        login(session, EMAIL, password).andExpect(status().isOk()).andExpect(content().string(""));

        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isOk());
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isOk());
    }

    @Test
    void wrongPasswordIsRejected() throws Exception {
        MockHttpSession session = new MockHttpSession();

        login(session, EMAIL, "wrong-" + password)
                .andExpect(status().isUnauthorized())
                .andExpect(content().json(LOGIN_FAILED));

        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void unknownEmailGetsTheSameResponseAsAWrongPassword() throws Exception {
        login(new MockHttpSession(), "nobody@example.com", password)
                .andExpect(status().isUnauthorized())
                .andExpect(content().json(LOGIN_FAILED));
    }

    @Test
    void inactiveUserGetsTheSameResponseAsAWrongPassword() throws Exception {
        givenUser("inactive@example.com", Role.EMPLOYEE, false, passwordHash);
        MockHttpSession session = new MockHttpSession();

        login(session, "inactive@example.com", password)
                .andExpect(status().isUnauthorized())
                .andExpect(content().json(LOGIN_FAILED));

        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void emailIsNotCaseOrSpaceSensitive() throws Exception {
        login(new MockHttpSession(), "  Manager@Example.COM  ", password).andExpect(status().isOk());
    }

    @Test
    void oversizedPasswordIsAnOrdinaryFailedLogin() throws Exception {
        // 200 single-byte characters, then 40 two-byte characters (80 bytes).
        for (String tooLong : new String[] { "x".repeat(200), "é".repeat(40) }) {
            login(new MockHttpSession(), EMAIL, tooLong)
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().json(LOGIN_FAILED));
        }
    }

    @Test
    void extraCharactersBeyondTheByteLimitAreNotSilentlyIgnored() throws Exception {
        String longest = "a".repeat(LengthLimitedBCryptPasswordEncoder.MAX_PASSWORD_BYTES);
        givenUser("long@example.com", Role.EMPLOYEE, true, passwordEncoder.encode(longest));

        login(new MockHttpSession(), "long@example.com", longest).andExpect(status().isOk());
        login(new MockHttpSession(), "long@example.com", longest + "b").andExpect(status().isUnauthorized());
    }

    // --- Identity, roles and secrets ---

    @Test
    void meReturnsIdentityAndDepartmentButNoPasswordData() throws Exception {
        MockHttpSession session = new MockHttpSession();
        login(session, EMAIL, password).andExpect(status().isOk());

        String body = mvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.fullName").value("Test User"))
                .andExpect(jsonPath("$.email").value(EMAIL))
                .andExpect(jsonPath("$.role").value("MANAGER"))
                .andExpect(jsonPath("$.department.id").value(10))
                .andExpect(jsonPath("$.department.name").value("IT"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContainIgnoringCase("password").doesNotContain(passwordHash);
    }

    @Test
    void passwordHashIsErasedFromThePrincipalKeptInTheSession() throws Exception {
        MockHttpSession session = new MockHttpSession();
        login(session, EMAIL, password).andExpect(status().isOk());

        AuthenticatedUser principal = principalIn(session);

        assertThat(principal.getPassword()).isNull();
        assertThat(principal.toString()).doesNotContain(passwordHash);
    }

    @ParameterizedTest
    @EnumSource(Role.class)
    void eachRoleBecomesTheMatchingAuthority(Role role) throws Exception {
        String email = "role@example.com";
        givenUser(email, role, true, passwordHash);
        MockHttpSession session = new MockHttpSession();

        login(session, email, password).andExpect(status().isOk());

        assertThat(principalIn(session).getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_" + role.name());
    }

    // --- Protected by default ---

    @Test
    void unauthenticatedRequestGets401AsJsonWithoutARedirect() throws Exception {
        for (String path : new String[] { "/api/auth/me", "/api/anything-else", "/no-such-page" }) {
            mvc.perform(get(path))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(header().doesNotExist(HttpHeaders.LOCATION));
        }
    }

    @Test
    void theLoginPathBelongsToTheFrontendAndIsNotSpringsOwnLoginPage() throws Exception {
        // Public since the React build is served by this application.
        mvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("/index.html"))
                .andExpect(header().doesNotExist(HttpHeaders.LOCATION));
    }

    @Test
    void httpBasicAuthenticationIsNotAccepted() throws Exception {
        mvc.perform(get("/api/auth/me").with(httpBasic(EMAIL, password)))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
    }

    // --- CSRF ---

    @Test
    void csrfTokenIsPublicAndNotCached() throws Exception {
        mvc.perform(get("/api/auth/csrf"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.headerName").value("X-CSRF-TOKEN"))
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
    }

    @Test
    void loginWithoutOrWithAWrongCsrfTokenIsRejected() throws Exception {
        MockHttpSession session = new MockHttpSession();
        Csrf csrf = fetchCsrf(session);

        mvc.perform(post("/api/auth/login").session(session)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("email", EMAIL).param("password", password))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/login").session(session)
                        .header(csrf.headerName(), "not-the-token")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("email", EMAIL).param("password", password))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void logoutWithoutCsrfTokenIsRejectedAndTheUserStaysLoggedIn() throws Exception {
        MockHttpSession session = new MockHttpSession();
        login(session, EMAIL, password).andExpect(status().isOk());

        mvc.perform(post("/api/auth/logout").session(session)).andExpect(status().isForbidden());

        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isOk());
    }

    // --- The whole journey ---

    @Test
    void loginThenProtectedRequestThenLogout() throws Exception {
        MockHttpSession session = new MockHttpSession();
        Csrf beforeLogin = fetchCsrf(session);
        String sessionIdBeforeLogin = session.getId();

        mvc.perform(post("/api/auth/login").session(session)
                        // A browser sends its session ID in a cookie. MockMvc has to be told, otherwise
                        // Spring Security sees no client-supplied ID that would need replacing.
                        .with(request -> {
                            request.setRequestedSessionId(sessionIdBeforeLogin);
                            return request;
                        })
                        .header(beforeLogin.headerName(), beforeLogin.token())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("email", EMAIL).param("password", password))
                .andExpect(status().isOk());

        // Session fixation protection: the session has a new ID.
        assertThat(session.getId()).isNotEqualTo(sessionIdBeforeLogin);

        // The token from before login no longer works.
        mvc.perform(post("/api/auth/logout").session(session)
                        .header(beforeLogin.headerName(), beforeLogin.token()))
                .andExpect(status().isForbidden());

        Csrf afterLogin = fetchCsrf(session);
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isOk());

        mvc.perform(post("/api/auth/logout").session(session)
                        .header(afterLogin.headerName(), afterLogin.token()))
                .andExpect(status().isNoContent());

        assertThat(session.isInvalid()).isTrue();
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
    }

    // --- Helpers ---

    private record Csrf(String headerName, String token) {
    }

    private Csrf fetchCsrf(MockHttpSession session) throws Exception {
        String body = mvc.perform(get("/api/auth/csrf").session(session))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode json = jsonMapper.readTree(body);
        return new Csrf(json.get("headerName").asString(), json.get("token").asString());
    }

    private ResultActions login(MockHttpSession session, String email, String rawPassword) throws Exception {
        Csrf csrf = fetchCsrf(session);
        return mvc.perform(post("/api/auth/login").session(session)
                .header(csrf.headerName(), csrf.token())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("email", email)
                .param("password", rawPassword));
    }

    private AuthenticatedUser principalIn(MockHttpSession session) {
        SecurityContext context = (SecurityContext) session
                .getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        return (AuthenticatedUser) context.getAuthentication().getPrincipal();
    }

    private void givenUser(String email, Role role, boolean active, String hash) {
        Department department = new Department("IT");
        ReflectionTestUtils.setField(department, "id", 10L);
        User user = new User("Test User", email, hash, role, department);
        user.setActive(active);
        ReflectionTestUtils.setField(user, "id", 1L);
        given(users.findWithDepartmentByEmail(email)).willReturn(Optional.of(user));
    }
}
