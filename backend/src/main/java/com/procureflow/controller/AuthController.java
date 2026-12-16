package com.procureflow.controller;

import com.procureflow.dto.CsrfResponse;
import com.procureflow.dto.CurrentUserResponse;
import com.procureflow.security.AuthenticatedUser;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Login and logout are not here: Spring Security handles them (see SecurityConfig). */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    /** Public. Call it before logging in, and again after logging in or out. */
    @GetMapping("/csrf")
    public ResponseEntity<CsrfResponse> csrf(CsrfToken token) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new CsrfResponse(token.getHeaderName(), token.getToken()));
    }

    @GetMapping("/me")
    public CurrentUserResponse me(@AuthenticationPrincipal AuthenticatedUser user) {
        return new CurrentUserResponse(user.getId(), user.getFullName(), user.getEmail(), user.getRole(),
                new CurrentUserResponse.DepartmentSummary(user.getDepartmentId(), user.getDepartmentName()));
    }
}
