package com.kiwi.server.auth;

import com.kiwi.server.exception.ValidationException;

import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Registration and login input rules. Login deliberately does not validate
 * format: every bad credential must return the same 401 response.
 */
public final class AuthValidator {
    private static final Logger logger = LoggerFactory.getLogger(AuthValidator.class);

    public static final int MIN_USERNAME_LENGTH = 3;
    public static final int MAX_USERNAME_LENGTH = 100;
    public static final int MIN_PASSWORD_BYTES = 8;
    public static final int MAX_PASSWORD_BYTES = 72;

    private AuthValidator() {
    }

    public static String requireValidUsername(String rawUsername) {
        logger.debug("Validating username");
        if (rawUsername == null) {
            throw new ValidationException("Username is required");
        }
        String username = rawUsername.trim();
        int length = username.codePointCount(0, username.length());
        if (length < MIN_USERNAME_LENGTH || length > MAX_USERNAME_LENGTH) {
            throw new ValidationException("Username must be between "
                    + MIN_USERNAME_LENGTH + " and " + MAX_USERNAME_LENGTH + " characters");
        }
        if (username.codePoints().anyMatch(Character::isISOControl)) {
            throw new ValidationException("Username must not contain control characters");
        }
        return username;
    }

    public static void requireValidPassword(String password) {
        logger.debug("Validating password");
        if (password == null) {
            throw new ValidationException("Password is required");
        }
        int bytes = password.getBytes(StandardCharsets.UTF_8).length;
        if (bytes < MIN_PASSWORD_BYTES) {
            throw new ValidationException("Password must be at least "
                    + MIN_PASSWORD_BYTES + " UTF-8 bytes");
        }
        if (bytes > MAX_PASSWORD_BYTES) {
            throw new ValidationException("Password must be at most "
                    + MAX_PASSWORD_BYTES + " UTF-8 bytes");
        }
    }

    public static String normalizeLoginUsername(String rawUsername) {
        return rawUsername == null ? "" : rawUsername.trim();
    }

    public static boolean exceedsBcryptLimit(String password) {
        return password != null
                && password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES;
    }
}
