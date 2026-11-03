package com.kiwi.server.dto;

public record RevokeInviteResponse(long conversationId, boolean revoked) {
}
