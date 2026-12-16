package com.procureflow.security;

import java.nio.charset.StandardCharsets;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * BCrypt only uses the first 72 bytes of a password. This wrapper refuses anything longer, so that a
 * long password is never silently cut short. The limit is in UTF-8 bytes, not characters: many
 * characters take two to four bytes.
 */
public class LengthLimitedBCryptPasswordEncoder implements PasswordEncoder {

    public static final int MAX_PASSWORD_BYTES = 72;

    /** BCrypt cost: each step up doubles the time needed to compute a hash. */
    private static final int WORK_FACTOR = 12;

    private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder(WORK_FACTOR);

    @Override
    public String encode(CharSequence rawPassword) {
        if (isTooLong(rawPassword)) {
            throw new IllegalArgumentException("Password must be at most " + MAX_PASSWORD_BYTES + " bytes");
        }
        return bcrypt.encode(rawPassword);
    }

    /** Returns false for an over-long password, which becomes an ordinary failed login. */
    @Override
    public boolean matches(CharSequence rawPassword, String encodedPassword) {
        return rawPassword != null && !isTooLong(rawPassword) && bcrypt.matches(rawPassword, encodedPassword);
    }

    public static boolean isTooLong(CharSequence password) {
        return password.toString().getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES;
    }
}
