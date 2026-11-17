package com.kiwi.server.dto.response;

public final class RevokeInviteResponse {
    private final long conversationId;
    private final boolean revoked;

    public RevokeInviteResponse(long conversationId, boolean revoked) {
        this.conversationId = conversationId;
        this.revoked = revoked;
    }

    public long getConversationId() {
        return conversationId;
    }

    public boolean isRevoked() {
        return revoked;
    }
}
