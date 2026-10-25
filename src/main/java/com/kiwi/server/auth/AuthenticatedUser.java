package com.kiwi.server.auth;

import java.util.UUID;

public final class AuthenticatedUser {
    private final long userId;
    private final String username;
    private final UUID sessionId;

    public AuthenticatedUser(long userId, String username, UUID sessionId) {
        this.userId = userId;
        this.username = username;
        this.sessionId = sessionId;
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
}
