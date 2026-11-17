package com.kiwi.server.dto.mapper;

import com.kiwi.server.dto.response.KeyBundleResponse;
import com.kiwi.server.model.KeyBundle;


/**
 * Entity-to-DTO mapping. Key values are copied verbatim.
 */
public final class KeyViewMapper {
    private KeyViewMapper() {
    }

    public static KeyBundleResponse toResponse(KeyBundle bundle) {
        return new KeyBundleResponse(bundle.getUserId(),
                bundle.getEncryptionPublicKey(), bundle.getIdentitySigningPublicKey(),
                bundle.getUpdatedAt());
    }
}
