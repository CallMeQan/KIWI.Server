package com.kiwi.server.service.auth;

import com.kiwi.server.exception.ValidationException;

public final class AuthValidator {
    public static final int MIN_USERNAME_LENGTH = 3;
    public static final int MAX_USERNAME_LENGTH = 100;
    public static final int MIN_PASSWORD_LENGTH = 8;
    public static final int MAX_PASSWORD_LENGTH = 72;

    private AuthValidator() {
    }

    public static String requireValidUsername(String rawUsername) {
        if (rawUsername == null) {
            throw new ValidationException("Username is required");
        }
        String username = rawUsername.trim();
        int length = username.codePointCount(0, username.length());
        if (length < MIN_USERNAME_LENGTH || length > MAX_USERNAME_LENGTH) {
            throw new ValidationException("Username must be between "
                    + MIN_USERNAME_LENGTH + " and " + MAX_USERNAME_LENGTH + " characters");
        }
        for (int i = 0; i < username.length(); i++) {
            if (Character.isISOControl(username.charAt(i))) {
                throw new ValidationException("Username must not contain control characters");
            }
        }
        return username;
    }

    public static void requireValidPassword(String password) {
        if (password == null) {
            throw new ValidationException("Password is required");
        }
        int length = characterCount(password);
        if (length < MIN_PASSWORD_LENGTH) {
            throw new ValidationException("Password must be at least "
                    + MIN_PASSWORD_LENGTH + " characters");
        }
        if (length > MAX_PASSWORD_LENGTH) {
            throw new ValidationException("Password must be at most "
                    + MAX_PASSWORD_LENGTH + " characters");
        }
    }

    public static String normalizeLoginUsername(String rawUsername) {
        return rawUsername == null ? "" : rawUsername.trim();
    }

    /** True for a password longer than any account can have, so it need not be hashed at all. */
    public static boolean exceedsPasswordLimit(String password) {
        return password != null && characterCount(password) > MAX_PASSWORD_LENGTH;
    }

    /** Characters as a person counts them: "é" is one, and so is an emoji made of two Java chars. */
    private static int characterCount(String text) {
        return text.codePointCount(0, text.length());
    }
}
