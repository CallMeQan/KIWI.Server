package com.callmeqan.model;

import java.time.Instant;

public record UserProfile(
        String id,
        String username,
        String publicKey,
        Instant createdAt
) {
}
