package com.procureflow.security;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.procureflow.entity.Department;
import com.procureflow.entity.Role;
import com.procureflow.entity.User;
import com.procureflow.repository.UserRepository;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Shows that the role rules later features will use are enforced. The endpoints exist only in this
 * test; the application has none like them.
 */
@WebMvcTest(MethodSecurityTests.RoleProtectedEndpoints.class)
@Import({ SecurityConfig.class, ApiErrorHandler.class, AppUserDetailsService.class,
        MethodSecurityTests.RoleProtectedEndpoints.class })
class MethodSecurityTests {

    @Autowired
    private MockMvc mvc;
    @MockitoBean
    private UserRepository users;

    @RestController
    static class RoleProtectedEndpoints {

        @GetMapping("/test/manager-stage")
        @PreAuthorize("hasRole('MANAGER')")
        public String managerStage() {
            return "ok";
        }

        @GetMapping("/test/finance-stage")
        @PreAuthorize("hasRole('FINANCE')")
        public String financeStage() {
            return "ok";
        }

        @GetMapping("/test/any-role")
        public String anyRole() {
            return "ok";
        }
    }

    @ParameterizedTest
    @CsvSource({
            "EMPLOYEE, /test/manager-stage, 403",
            "MANAGER,  /test/manager-stage, 200",
            "FINANCE,  /test/manager-stage, 403",
            "EMPLOYEE, /test/finance-stage, 403",
            "MANAGER,  /test/finance-stage, 403",
            "FINANCE,  /test/finance-stage, 200",
            "EMPLOYEE, /test/any-role, 200",
            "MANAGER,  /test/any-role, 200",
            "FINANCE,  /test/any-role, 200"
    })
    void rolesAreEnforced(Role role, String path, int expectedStatus) throws Exception {
        AuthenticatedUser principal = new AuthenticatedUser(
                new User("Test User", "user@example.com", "unused", role, new Department("IT")));

        mvc.perform(get(path).with(user(principal))).andExpect(status().is(expectedStatus));
    }

    @ParameterizedTest
    @CsvSource({ "/test/manager-stage", "/test/finance-stage", "/test/any-role" })
    void anonymousRequestsGet401(String path) throws Exception {
        mvc.perform(get(path))
                .andExpect(status().isUnauthorized())
                .andExpect(content().json("{\"status\":401}"));
    }
}
