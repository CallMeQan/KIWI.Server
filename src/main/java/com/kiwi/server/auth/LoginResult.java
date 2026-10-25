package com.kiwi.server.auth;

import com.kiwi.server.model.User;

import java.time.Instant;
import java.util.UUID;

public final class LoginResult {
    private final User user;
    private final String token;
    private final Instant issuedAt;
    private final Instant expiresAt;
    private final UUID sessionId;

    public LoginResult(User user, String token, Instant issuedAt, Instant expiresAt,
                       UUID sessionId) {
        this.user = user;
        this.token = token;
        this.issuedAt = issuedAt;
        this.expiresAt = expiresAt;
        this.sessionId = sessionId;
    }

    public User getUser() {
        return user;
    }

    public String getToken() {
        return token;
    }

    public Instant getIssuedAt() {
        return issuedAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public UUID getSessionId() {
        return sessionId;
    }
}
