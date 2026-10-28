package com.kiwi.server.dto;

/**
 * Key bundle upload body. Values are opaque and are never normalized.
 */
public class KeyBundleRequest {
    private String identityKey;
    private String signedPreKey;
    private String preKeySignature;

    public KeyBundleRequest() {
    }

    public KeyBundleRequest(String identityKey, String signedPreKey,
                            String preKeySignature) {
        this.identityKey = identityKey;
        this.signedPreKey = signedPreKey;
        this.preKeySignature = preKeySignature;
    }

    public String getIdentityKey() {
        return identityKey;
    }

    public void setIdentityKey(String identityKey) {
        this.identityKey = identityKey;
    }

    public String getSignedPreKey() {
        return signedPreKey;
    }

    public void setSignedPreKey(String signedPreKey) {
        this.signedPreKey = signedPreKey;
    }

    public String getPreKeySignature() {
        return preKeySignature;
    }

    public void setPreKeySignature(String preKeySignature) {
        this.preKeySignature = preKeySignature;
    }
}
