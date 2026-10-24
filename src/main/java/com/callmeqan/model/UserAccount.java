package com.callmeqan.model;

import java.time.Instant;

/**
 * Internal user record. Never serialize this directly: it contains the password hash.
 */
public record UserAccount(
        String id,
        String username,
        String passwordHash,
        String publicKey,
        Instant createdAt
) {
    public UserProfile toProfile() {
        return new UserProfile(id, username, publicKey, createdAt);
    }
}
