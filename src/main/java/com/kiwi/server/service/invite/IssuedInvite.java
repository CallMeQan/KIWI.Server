package com.kiwi.server.service.invite;

import java.time.Instant;

/**
 * The one-time view of a freshly minted invite. The raw code is never stored.
 */
public final class IssuedInvite {
    private final long inviteId;
    private final String code;
    private final Instant expiresAt;

    public IssuedInvite(long inviteId, String code, Instant expiresAt) {
        this.inviteId = inviteId;
        this.code = code;
        this.expiresAt = expiresAt;
    }

    public long getInviteId() {
        return inviteId;
    }

    public String getCode() {
        return code;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
