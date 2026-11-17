package com.kiwi.server.dto.request;

public class GroupConversationRequest {
    private String encryptedMeta;

    public String getEncryptedMeta() {
        return encryptedMeta;
    }

    public void setEncryptedMeta(String encryptedMeta) {
        this.encryptedMeta = encryptedMeta;
    }
}
