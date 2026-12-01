package com.kiwi.server.service.auth;

import com.kiwi.server.service.delivery.TokenHasher;
import org.mindrot.jbcrypt.BCrypt;

import java.nio.charset.StandardCharsets;

/**
 * BCrypt only reads the first 72 bytes of its input, but a 72 character password with accented
 * letters is longer than that. Such a password is first shortened with SHA-256 (64 hex
 * characters), so every byte of it still counts. Passwords of up to 72 bytes are hashed
 * directly, so accounts created earlier keep working.
 */
public final class BCryptPasswordHasher implements PasswordHasher {
    public static final int COST = 12;
    public static final int BCRYPT_MAX_BYTES = 72;
    /** Marks a shortened password. Input that starts with it is shortened too, so the two never mix. */
    private static final String PREHASH_PREFIX = "sha256:";

    @Override
    public String hash(String rawPassword) {
        return BCrypt.hashpw(bcryptInput(rawPassword), BCrypt.gensalt(COST));
    }

    @Override
    public boolean verify(String rawPassword, String passwordHash) {
        if (rawPassword == null || passwordHash == null || passwordHash.isBlank()) {
            return false;
        }
        try {
            return BCrypt.checkpw(bcryptInput(rawPassword), passwordHash);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String bcryptInput(String password) {
        int bytes = password.getBytes(StandardCharsets.UTF_8).length;
        if (bytes <= BCRYPT_MAX_BYTES && !password.startsWith(PREHASH_PREFIX)) {
            return password;
        }
        // TokenHasher is the server's one SHA-256 helper (see SecurityInvariantTest).
        return PREHASH_PREFIX + TokenHasher.hash(password);
    }
}
