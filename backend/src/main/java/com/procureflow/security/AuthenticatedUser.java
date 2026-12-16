package com.procureflow.security;

import java.util.Collection;
import java.util.List;

import com.procureflow.entity.Role;
import com.procureflow.entity.User;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * The logged-in user, as kept in the HTTP session. It copies plain values out of the entity, so
 * nothing needs to be loaded from the database later.
 *
 * <p>These values are a snapshot taken at login. Business operations must re-read the user's current
 * status, role and department from the database.
 */
public class AuthenticatedUser implements UserDetails, CredentialsContainer {

    private static final long serialVersionUID = 1L;

    private final Long id;
    private final String fullName;
    private final String email;
    private final Role role;
    private final Long departmentId;
    private final String departmentName;
    private final boolean active;

    /** Needed only while the password is being checked. */
    private String passwordHash;

    /** The user's department must already be loaded. */
    public AuthenticatedUser(User user) {
        this.id = user.getId();
        this.fullName = user.getFullName();
        this.email = user.getEmail();
        this.role = user.getRole();
        this.departmentId = user.getDepartment().getId();
        this.departmentName = user.getDepartment().getName();
        this.active = user.isActive();
        this.passwordHash = user.getPasswordHash();
    }

    /** Spring Security calls this straight after a successful login. */
    @Override
    public void eraseCredentials() {
        passwordHash = null;
    }

    /** hasRole('MANAGER') checks for the authority ROLE_MANAGER. */
    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return email;
    }

    /** Inactive accounts are refused at login. */
    @Override
    public boolean isEnabled() {
        return active;
    }

    public Long getId() {
        return id;
    }

    public String getFullName() {
        return fullName;
    }

    public String getEmail() {
        return email;
    }

    public Role getRole() {
        return role;
    }

    public Long getDepartmentId() {
        return departmentId;
    }

    public String getDepartmentName() {
        return departmentName;
    }

    /** Deliberately leaves out the password hash. */
    @Override
    public String toString() {
        return "AuthenticatedUser[id=" + id + ", role=" + role + "]";
    }
}
