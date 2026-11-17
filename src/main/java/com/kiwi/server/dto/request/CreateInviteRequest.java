package com.kiwi.server.dto.request;

public final class CreateInviteRequest {
    private final Long expiresInMinutes;

    public CreateInviteRequest(Long expiresInMinutes) {
        this.expiresInMinutes = expiresInMinutes;
    }

    public Long getExpiresInMinutes() {
        return expiresInMinutes;
    }
}
