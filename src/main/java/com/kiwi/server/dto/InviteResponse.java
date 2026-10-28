package com.kiwi.server.dto;

import java.time.Instant;

public class InviteResponse {
    private long inviteId;
    private String code;
    private Instant expiresAt;

    public InviteResponse() {
    }

    public InviteResponse(long inviteId, String code, Instant expiresAt) {
        this.inviteId = inviteId;
        this.code = code;
        this.expiresAt = expiresAt;
    }

    public long getInviteId() {
        return inviteId;
    }

    public void setInviteId(long inviteId) {
        this.inviteId = inviteId;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(Instant expiresAt) {
        this.expiresAt = expiresAt;
    }
}
