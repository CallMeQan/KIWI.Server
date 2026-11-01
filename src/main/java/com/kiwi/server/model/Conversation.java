package com.kiwi.server.model;

import java.time.Instant;

/**
 * Chat metadata base type. The server routes by membership and treats
 * {@code encryptedMeta} as opaque client ciphertext.
 */
public abstract class Conversation {
    private long conversationId;
    private String encryptedMeta;
    private long lastMsgId;
    private long epoch;
    private Instant createdAt;

    public abstract String getType();

    public boolean supportsGroupMetadata() {
        return false;
    }

    public long getConversationId() {
        return conversationId;
    }

    public void setConversationId(long conversationId) {
        this.conversationId = conversationId;
    }

    public String getEncryptedMeta() {
        return encryptedMeta;
    }

    public void setEncryptedMeta(String encryptedMeta) {
        this.encryptedMeta = encryptedMeta;
    }

    public long getLastMsgId() {
        return lastMsgId;
    }

    public void setLastMsgId(long lastMsgId) {
        this.lastMsgId = lastMsgId;
    }

    public long getEpoch() {
        return epoch;
    }

    public void setEpoch(long epoch) {
        this.epoch = epoch;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
