package com.kiwi.server.auth.records;

import java.time.Instant;
import java.util.UUID;

public record ParsedToken(long userId, String username, UUID sessionId, Instant issuedAt, Instant expiresAt) {
}
