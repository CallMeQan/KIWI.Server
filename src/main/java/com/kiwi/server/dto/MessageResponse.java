package com.kiwi.server.dto;

import java.time.Instant;

public class MessageResponse {
    private long messageId;
    private long conversationId;
    private String ciphertext;
    private String iv;
    private String messageType;
    private String clientMsgId;
    private Instant createdAt;

    public MessageResponse() {
    }

    public MessageResponse(long messageId, long conversationId, String ciphertext,
                           String iv, String messageType, String clientMsgId,
                           Instant createdAt) {
        this.messageId = messageId;
        this.conversationId = conversationId;
        this.ciphertext = ciphertext;
        this.iv = iv;
        this.messageType = messageType;
        this.clientMsgId = clientMsgId;
        this.createdAt = createdAt;
    }

    public long getMessageId() {
        return messageId;
    }

    public void setMessageId(long messageId) {
        this.messageId = messageId;
    }

    public long getConversationId() {
        return conversationId;
    }

    public void setConversationId(long conversationId) {
        this.conversationId = conversationId;
    }

    public String getCiphertext() {
        return ciphertext;
    }

    public void setCiphertext(String ciphertext) {
        this.ciphertext = ciphertext;
    }

    public String getIv() {
        return iv;
    }

    public void setIv(String iv) {
        this.iv = iv;
    }

    public String getMessageType() {
        return messageType;
    }

    public void setMessageType(String messageType) {
        this.messageType = messageType;
    }

    public String getClientMsgId() {
        return clientMsgId;
    }

    public void setClientMsgId(String clientMsgId) {
        this.clientMsgId = clientMsgId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
