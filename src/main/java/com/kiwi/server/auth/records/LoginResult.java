package com.kiwi.server.auth.records;

import com.kiwi.server.model.User;

import java.time.Instant;
import java.util.UUID;

public record LoginResult(User user, String token, Instant issuedAt, Instant expiresAt, UUID sessionId) {
}
