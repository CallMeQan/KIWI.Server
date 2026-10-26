package com.kiwi.server.dto;

import java.time.Instant;

public class UserResponse {
    private long userId;
    private String username;
    private String displayName;
    private Instant createdAt;

    public UserResponse() {
    }

    public UserResponse(long userId, String username, String displayName, Instant createdAt) {
        this.userId = userId;
        this.username = username;
        this.displayName = displayName;
        this.createdAt = createdAt;
    }

    public long getUserId() {
        return userId;
    }

    public void setUserId(long userId) {
        this.userId = userId;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
