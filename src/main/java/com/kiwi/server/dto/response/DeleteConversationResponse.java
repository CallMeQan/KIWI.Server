package com.kiwi.server.dto.response;

public class DeleteConversationResponse {
    private long conversationId;
    private boolean deleted;

    public DeleteConversationResponse() {
    }

    public DeleteConversationResponse(long conversationId, boolean deleted) {
        this.conversationId = conversationId;
        this.deleted = deleted;
    }

    public long getConversationId() {
        return conversationId;
    }

    public void setConversationId(long conversationId) {
        this.conversationId = conversationId;
    }

    public boolean isDeleted() {
        return deleted;
    }

    public void setDeleted(boolean deleted) {
        this.deleted = deleted;
    }
}
