package com.kiwi.server.dto;

public class UpdateMetaRequest {
    private String encryptedMeta;

    public String getEncryptedMeta() {
        return encryptedMeta;
    }

    public void setEncryptedMeta(String encryptedMeta) {
        this.encryptedMeta = encryptedMeta;
    }
}
