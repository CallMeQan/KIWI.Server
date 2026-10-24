package com.callmeqan.model;

import java.time.Instant;

public record AuthResponse(
        String token,
        String tokenType,
        Instant expiresAt,
        UserProfile user
) {
}
