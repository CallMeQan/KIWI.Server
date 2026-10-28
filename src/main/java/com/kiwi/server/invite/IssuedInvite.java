package com.kiwi.server.invite;

import java.time.Instant;

/**
 * Raw invite code returned once at mint time. It is never stored.
 */
public record IssuedInvite(long inviteId, String code, Instant expiresAt) {
}
