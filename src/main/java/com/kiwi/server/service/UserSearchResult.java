package com.kiwi.server.service;

public final class UserSearchResult {
    private final long userId;
    private final String username;

    public UserSearchResult(long userId, String username) {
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
