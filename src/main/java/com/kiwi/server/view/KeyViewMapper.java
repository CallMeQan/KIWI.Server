package com.kiwi.server.view;

import com.kiwi.server.dto.KeyBundleResponse;
import com.kiwi.server.model.KeyBundle;

import java.util.Objects;

/**
 * Entity-to-DTO mapping. Key values are copied verbatim.
 */
public final class KeyViewMapper {
    private KeyViewMapper() {
    }

    public static KeyBundleResponse toResponse(KeyBundle bundle) {
        Objects.requireNonNull(bundle, "bundle");
        return new KeyBundleResponse(bundle.getUserId(), bundle.getIdentityKey(),
                bundle.getSignedPreKey(), bundle.getPreKeySignature(),
                bundle.getUpdatedAt());
    }
}
