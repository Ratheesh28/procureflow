package com.procureflow.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import com.procureflow.security.LengthLimitedBCryptPasswordEncoder;
import org.junit.jupiter.api.Test;

class PasswordHashToolTests {

    @Test
    void producesAHashTheApplicationAccepts() {
        String password = "test-" + UUID.randomUUID();

        String hash = PasswordHashTool.hash(password);

        assertThat(hash).startsWith("$2a$12$").hasSize(60);
        assertThat(new LengthLimitedBCryptPasswordEncoder().matches(password, hash)).isTrue();
    }

    @Test
    void refusesPasswordsThatAreTooShortOrTooLong() {
        assertThatThrownBy(() -> PasswordHashTool.hash("x".repeat(11))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PasswordHashTool.hash("é".repeat(37))).isInstanceOf(IllegalArgumentException.class);
    }
}
