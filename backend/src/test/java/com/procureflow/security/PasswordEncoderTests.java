package com.procureflow.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class PasswordEncoderTests {

    private final LengthLimitedBCryptPasswordEncoder encoder = new LengthLimitedBCryptPasswordEncoder();

    @Test
    void storesASaltedBCryptHashWithWorkFactor12() {
        String password = "test-" + UUID.randomUUID();

        String first = encoder.encode(password);
        String second = encoder.encode(password);

        assertThat(first).startsWith("$2a$12$").doesNotContain(password).isNotEqualTo(second);
        assertThat(encoder.matches(password, first)).isTrue();
        assertThat(encoder.matches(password + "x", first)).isFalse();
    }

    @Test
    void limitIs72BytesNot72Characters() {
        String exactly72Bytes = "é".repeat(36); // 36 characters, two bytes each
        String hash = encoder.encode(exactly72Bytes);

        assertThat(encoder.matches(exactly72Bytes, hash)).isTrue();
        assertThat(encoder.matches(exactly72Bytes + "a", hash)).isFalse();
        assertThatThrownBy(() -> encoder.encode(exactly72Bytes + "a"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
