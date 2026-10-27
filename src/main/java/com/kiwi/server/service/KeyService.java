package com.kiwi.server.service;

import com.kiwi.server.model.KeyBundle;

public interface KeyService {
    /**
     * Replaces the caller's full public bundle. Values are stored verbatim.
     */
    KeyBundle upload(long userId, String identityKey, String signedPreKey,
                     String preKeySignature);

    /**
     * Returns another user's public bundle.
     *
     * @throws com.kiwi.server.exception.NotFoundException when the user is
     *         missing, soft-deleted, or has no bundle
     */
    KeyBundle get(long targetUserId);
}
