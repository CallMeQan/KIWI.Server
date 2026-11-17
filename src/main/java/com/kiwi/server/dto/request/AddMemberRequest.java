package com.kiwi.server.dto.request;

public final class AddMemberRequest {
    private final long userId;

    public AddMemberRequest(long userId) {
        this.userId = userId;
    }

    public long getUserId() {
        return userId;
    }
}
