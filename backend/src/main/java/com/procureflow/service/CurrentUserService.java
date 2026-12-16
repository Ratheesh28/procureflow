package com.procureflow.service;

import com.procureflow.entity.User;
import com.procureflow.exception.ReauthenticationRequiredException;
import com.procureflow.repository.UserRepository;
import com.procureflow.security.AuthenticatedUser;
import org.springframework.stereotype.Service;

/**
 * Every business operation starts here. The session only remembers what was true at login, so the
 * account is read again from the database.
 */
@Service
public class CurrentUserService {

    private final UserRepository users;

    public CurrentUserService(UserRepository users) {
        this.users = users;
    }

    /**
     * Returns the acting user as they are now. If the account is gone or inactive, or its role or
     * department differ from the session, the user has to log in again.
     */
    public User require(AuthenticatedUser sessionUser) {
        User user = users.findWithDepartmentById(sessionUser.getId())
                .orElseThrow(ReauthenticationRequiredException::new);
        if (!user.isActive()
                || user.getRole() != sessionUser.getRole()
                || !user.getDepartment().getId().equals(sessionUser.getDepartmentId())) {
            throw new ReauthenticationRequiredException();
        }
        return user;
    }
}
