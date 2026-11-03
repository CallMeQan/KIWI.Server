package com.kiwi.server.dto;

public record CreateInviteRequest(Long expiresInMinutes) {
    public Long getExpiresInMinutes() {
        return expiresInMinutes;
    }
}
