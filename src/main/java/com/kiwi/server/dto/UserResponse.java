package com.kiwi.server.dto;

import java.time.Instant;

public record UserResponse(
        long userId,
        String username,
        String displayName,
        Instant createdAt
) {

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