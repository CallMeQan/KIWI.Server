package com.kiwi.server.dto.response;

import java.time.Instant;

public final class UserResponse {
    private final long userId;
    private final String username;
    private final String displayName;
    private final Instant createdAt;

    public UserResponse(long userId, String username, String displayName, Instant createdAt) {
        this.userId = userId;
        this.username = username;
        this.displayName = displayName;
        this.createdAt = createdAt;
    }


    public long getUserId() {
        return userId;
    }

    public String getUsername() {
        return username;
    }

    public String getDisplayName() {
        return displayName;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}