package com.kiwi.server.auth;

import java.time.Instant;
import java.util.UUID;

public final class ParsedToken {
    private final long userId;
    private final String username;
    private final UUID sessionId;
    private final Instant issuedAt;
    private final Instant expiresAt;

    public ParsedToken(long userId, String username, UUID sessionId,
                       Instant issuedAt, Instant expiresAt) {
        this.userId = userId;
        this.username = username;
        this.sessionId = sessionId;
        this.issuedAt = issuedAt;
        this.expiresAt = expiresAt;
    }

    public long getUserId() {
        return userId;
    }

    public String getUsername() {
        return username;
    }

    public UUID getSessionId() {
        return sessionId;
    }

    public Instant getIssuedAt() {
        return issuedAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
