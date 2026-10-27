package com.kiwi.server.auth.services;

import org.mindrot.jbcrypt.BCrypt;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * BCrypt wrapper. The cost is fixed at 12 and passwords are capped at the
 * 72-byte BCrypt limit so the hash never silently ignores trailing bytes.
 */
public final class BCryptPasswordHasher implements PasswordHasher {
    public static final int COST = 12;
    public static final int MAX_PASSWORD_BYTES = 72;

    @Override
    public String hash(String rawPassword) {
        Objects.requireNonNull(rawPassword, "rawPassword");
        if (rawPassword.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            throw new IllegalArgumentException(
                    "Password must be at most " + MAX_PASSWORD_BYTES + " UTF-8 bytes");
        }
        return BCrypt.hashpw(rawPassword, BCrypt.gensalt(COST));
    }

    @Override
    public boolean verify(String rawPassword, String passwordHash) {
        if (rawPassword == null || passwordHash == null || passwordHash.isBlank()) {
            return false;
        }
        if (rawPassword.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            return false;
        }
        try {
            return BCrypt.checkpw(rawPassword, passwordHash);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
