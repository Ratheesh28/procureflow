package com.procureflow.dto;

import com.procureflow.entity.User;

/** The only details of another user that the API reveals. */
public record UserSummary(Long id, String fullName) {

    public static UserSummary from(User user) {
        return new UserSummary(user.getId(), user.getFullName());
    }
}
