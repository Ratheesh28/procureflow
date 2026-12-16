package com.procureflow.dto;

import com.procureflow.entity.Role;

/** What a user may see about their own account. Has no password field by design. */
public record CurrentUserResponse(Long id, String fullName, String email, Role role, DepartmentSummary department) {

    public record DepartmentSummary(Long id, String name) {
    }
}
