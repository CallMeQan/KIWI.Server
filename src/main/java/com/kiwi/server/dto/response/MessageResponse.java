package com.kiwi.server.dto.response;

import java.time.Instant;

public class MessageResponse {
    private long messageId;
    private long sequence;
    private long conversationId;
    private long senderId;
    private String type;
    private Long recipientId;
    private Long epoch;
    private String ciphertext;
    private String iv;
    private String clientMsgId;
    private Instant createdAt;

    public MessageResponse() {
    }

    public MessageResponse(long messageId, long sequence, long conversationId,
                           long senderId, String type, Long recipientId, Long epoch,
                           String ciphertext, String iv, String clientMsgId,
                           Instant createdAt) {
        this.messageId = messageId;
        this.sequence = sequence;
        this.conversationId = conversationId;
        this.senderId = senderId;
        this.type = type;
        this.recipientId = recipientId;
        this.epoch = epoch;
        this.ciphertext = ciphertext;
        this.iv = iv;
        this.clientMsgId = clientMsgId;
        this.createdAt = createdAt;
    }

    public long getMessageId() {
        return messageId;
    }

    public void setMessageId(long messageId) {
        this.messageId = messageId;
    }

    public long getSequence() {
        return sequence;
    }

    public void setSequence(long sequence) {
        this.sequence = sequence;
    }

    public long getConversationId() {
        return conversationId;
    }

    public void setConversationId(long conversationId) {
        this.conversationId = conversationId;
    }

    public long getSenderId() {
        return senderId;
    }

    public void setSenderId(long senderId) {
        this.senderId = senderId;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getMessageType() {
        return type;
    }

    public Long getRecipientId() {
        return recipientId;
    }

    public void setRecipientId(Long recipientId) {
        this.recipientId = recipientId;
    }

    public Long getEpoch() {
        return epoch;
    }

    public void setEpoch(Long epoch) {
        this.epoch = epoch;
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
