package com.kiwi.server.dto.response;

import java.time.Instant;

public class SendMessageResponse {
    private long messageId;
    private String clientMsgId;
    private Instant createdAt;
    private boolean duplicate;

    public SendMessageResponse() {
    }

    public SendMessageResponse(long messageId, String clientMsgId, Instant createdAt,
                               boolean duplicate) {
        this.messageId = messageId;
        this.clientMsgId = clientMsgId;
        this.createdAt = createdAt;
        this.duplicate = duplicate;
    }

    public long getMessageId() {
        return messageId;
    }

    public void setMessageId(long messageId) {
        this.messageId = messageId;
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

    public boolean isDuplicate() {
        return duplicate;
    }

    public void setDuplicate(boolean duplicate) {
        this.duplicate = duplicate;
    }
}
