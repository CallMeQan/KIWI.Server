package com.kiwi.server.dto;

public record KeyBundleRequest(
        String identityKey,
        String signedPreKey,
        String preKeySignature
) {

    public String getIdentityKey() {
        return identityKey;
    }

    public String getSignedPreKey() {
        return signedPreKey;
    }

    public String getPreKeySignature() {
        return preKeySignature;
    }
}
