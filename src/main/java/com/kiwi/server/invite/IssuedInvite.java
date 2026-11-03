package com.kiwi.server.invite;

import java.time.Instant;

/**
 * The one-time view of a freshly minted invite. The raw code is never stored.
 */
public record IssuedInvite(long inviteId, String code, Instant expiresAt) {
}
