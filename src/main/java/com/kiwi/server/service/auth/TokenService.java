package com.kiwi.server.service.auth;


import java.time.Instant;
import java.util.UUID;

public interface TokenService {
    String issue(long userId, String username, UUID sessionId,
                 Instant issuedAt, Instant expiresAt);

    ParsedToken parse(String token);
}
