package com.kiwi.server.dto;

public record AddMemberRequest(long userId) {
    public long getUserId() {
        return userId;
    }
}
