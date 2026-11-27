package com.kiwi.server.service;

import com.kiwi.server.model.KeyBundle;

public interface KeyService {

    KeyBundle upload(long userId, String encryptionPublicKey,
                     String identitySigningPublicKey);

    KeyBundle get(long targetUserId);
}
