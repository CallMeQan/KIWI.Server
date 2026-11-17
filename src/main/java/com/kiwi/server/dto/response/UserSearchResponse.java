package com.kiwi.server.dto.response;

public final class UserSearchResponse {
    private final long userId;
    private final String username;

    public UserSearchResponse(long userId, String username) {
        this.userId = userId;
        this.username = username;
    }

    public long getUserId() {
        return userId;
    }

    public String getUsername() {
        return username;
    }
}
