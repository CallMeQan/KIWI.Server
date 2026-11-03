package com.kiwi.server.dto;

import java.time.Instant;

public record InviteResponse(long inviteId, long conversationId, String code,
                            Instant expiresAt) {
}
