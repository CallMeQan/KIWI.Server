package com.kiwi.server.dto.response;

import java.time.Instant;

public final class InviteResponse {
    private final long inviteId;
    private final long conversationId;
    private final String code;
    private final Instant expiresAt;

    public InviteResponse(long inviteId, long conversationId, String code, Instant expiresAt) {
        this.inviteId = inviteId;
        this.conversationId = conversationId;
        this.code = code;
        this.expiresAt = expiresAt;
    }

    public long getInviteId() {
        return inviteId;
    }

    public long getConversationId() {
        return conversationId;
    }

    public String getCode() {
        return code;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
