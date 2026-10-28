package com.kiwi.server.view;

import com.kiwi.server.dto.KeyBundleResponse;
import com.kiwi.server.model.KeyBundle;

import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Entity-to-DTO mapping. Key values are copied verbatim.
 */
public final class KeyViewMapper {
    private static final Logger logger = LoggerFactory.getLogger(KeyViewMapper.class);

    private KeyViewMapper() {
    }

    public static KeyBundleResponse toResponse(KeyBundle bundle) {
        Objects.requireNonNull(bundle, "bundle");
        logger.debug("Mapping key bundle response userId={}", bundle.getUserId());
        return new KeyBundleResponse(bundle.getUserId(), bundle.getIdentityKey(),
                bundle.getSignedPreKey(), bundle.getPreKeySignature(),
                bundle.getUpdatedAt());
    }
}
