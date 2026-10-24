package com.callmeqan.service;

import com.callmeqan.model.AuthResponse;
import com.callmeqan.model.LoginRequest;
import com.callmeqan.model.RegisterRequest;
import com.callmeqan.model.UserAccount;
import com.callmeqan.model.UserProfile;
import com.callmeqan.repository.UserRepository;
import com.callmeqan.utils.CryptoManager;
import com.callmeqan.utils.PasswordHasher;
import com.callmeqan.utils.exceptions.ConflictException;
import com.callmeqan.utils.exceptions.UnauthorizedException;
import com.callmeqan.utils.exceptions.ValidationException;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.regex.Pattern;

public class AuthService {
    private static final Duration TOKEN_TTL = Duration.ofHours(24);
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9_.-]{3,32}$");
    private static final int MIN_PASSWORD_LENGTH = 8;
    private static final int MAX_PASSWORD_LENGTH = 128;
    private static final int MAX_PUBLIC_KEY_LENGTH = 8192;
    private static final int TOKEN_BYTES = 32;

    private final UserRepository users;
    private final SecureRandom random = new SecureRandom();
    private final ConcurrentMap<String, SessionRecord> sessions = new ConcurrentHashMap<>();

    public AuthService(UserRepository users) {
        this.users = users;
    }

    public AuthResponse register(RegisterRequest request) {
        if (request == null) {
            throw new ValidationException("Request body is required");
        }

        String username = validateUsername(request.username());
        validatePassword(request.password());
        String publicKey = validatePublicKey(request.publicKey());

        Instant now = Instant.now();
        UserAccount account = new UserAccount(
                java.util.UUID.randomUUID().toString(),
                username,
                PasswordHasher.hash(request.password()),
                publicKey,
                now
        );

        if (!users.create(account)) {
            throw new ConflictException("Username is already taken");
        }

        return issueToken(account);
    }

    public AuthResponse login(LoginRequest request) {
        if (request == null) {
            throw new ValidationException("Request body is required");
        }

        String username = normalizeUsername(request.username());
        String password = request.password();
        if (username == null || password == null || password.isEmpty()) {
            throw new UnauthorizedException("Invalid username or password");
        }

        UserAccount account = users.findByUsername(username)
                .filter(user -> PasswordHasher.verify(password, user.passwordHash()))
                .orElseThrow(() -> new UnauthorizedException("Invalid username or password"));

        return issueToken(account);
    }

    public UserProfile authenticate(String token) {
        if (token == null || token.isBlank()) {
            throw new UnauthorizedException("Missing bearer token");
        }

        Instant now = Instant.now();
        SessionRecord session = sessions.get(token);
        if (session == null || session.expiresAt().isBefore(now)) {
            sessions.remove(token);
            throw new UnauthorizedException("Invalid or expired token");
        }

        return users.findByUsername(session.username())
                .map(UserAccount::toProfile)
                .orElseThrow(() -> {
                    sessions.remove(token);
                    return new UnauthorizedException("Invalid or expired token");
                });
    }

    private AuthResponse issueToken(UserAccount account) {
        Instant now = Instant.now();
        sessions.entrySet().removeIf(entry -> entry.getValue().expiresAt().isBefore(now));

        String token = newToken();
        Instant expiresAt = now.plus(TOKEN_TTL);
        sessions.put(token, new SessionRecord(account.username(), expiresAt));

        return new AuthResponse(token, "Bearer", expiresAt, account.toProfile());
    }

    private String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String validateUsername(String username) {
        String normalized = normalizeUsername(username);
        if (normalized == null || !USERNAME_PATTERN.matcher(normalized).matches()) {
            throw new ValidationException("Username must be 3-32 characters: letters, digits, '_', '-', '.'");
        }
        return normalized;
    }

    private static String normalizeUsername(String username) {
        if (username == null) {
            return null;
        }
        String trimmed = username.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static void validatePassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD_LENGTH
                || password.length() > MAX_PASSWORD_LENGTH) {
            throw new ValidationException(
                    "Password must be " + MIN_PASSWORD_LENGTH + "-" + MAX_PASSWORD_LENGTH + " characters");
        }
    }

    private static String validatePublicKey(String publicKey) {
        if (publicKey == null || publicKey.isBlank()) {
            return null;
        }

        String trimmed = publicKey.trim();
        if (trimmed.length() > MAX_PUBLIC_KEY_LENGTH) {
            throw new ValidationException("Public key is too large");
        }
        if (!CryptoManager.isValidPublicKey(trimmed)) {
            throw new ValidationException("publicKey must be a Base64-encoded RSA public key");
        }
        return trimmed;
    }

    private record SessionRecord(String username, Instant expiresAt) {
    }
}
