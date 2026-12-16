package com.procureflow.repository;

import java.util.Optional;

import com.procureflow.entity.User;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    /** Loads the user and department in one query, for use outside a transaction (login). */
    @EntityGraph(attributePaths = "department")
    Optional<User> findWithDepartmentByEmail(String email);

    boolean existsByEmail(String email);

    /** The user's current account, with department. */
    @EntityGraph(attributePaths = "department")
    Optional<User> findWithDepartmentById(Long id);
}
