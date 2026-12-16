package com.procureflow.tools;

import java.io.Console;
import java.util.Arrays;

import com.procureflow.security.LengthLimitedBCryptPasswordEncoder;

/**
 * Turns a password typed at the keyboard into the BCrypt hash stored in users.password_hash, so that
 * accounts can be created in a production database without any password appearing in a file, a command
 * or the shell history. Run it with {@code scripts/new-password-hash.ps1}. It connects to nothing.
 */
public final class PasswordHashTool {

    static final int MIN_LENGTH = 12;

    private PasswordHashTool() {
    }

    public static void main(String[] args) {
        Console console = System.console();
        char[] password = console == null ? null : console.readPassword("Password (hidden): ");
        if (password == null) {
            System.err.println("Run this in a terminal window: the password is typed there and never shown.");
            System.exit(2);
        }
        char[] repeated = console.readPassword("Repeat it: ");
        try {
            if (!Arrays.equals(password, repeated)) {
                System.err.println("The two entries differ.");
                System.exit(1);
            }
            System.out.println(hash(new String(password)));
        } catch (IllegalArgumentException refused) {
            System.err.println(refused.getMessage());
            System.exit(1);
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    static String hash(String password) {
        if (password.length() < MIN_LENGTH) {
            throw new IllegalArgumentException("Password must be at least " + MIN_LENGTH + " characters");
        }
        return new LengthLimitedBCryptPasswordEncoder().encode(password);
    }
}
