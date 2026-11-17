package com.kiwi.server.dto.response;

public class LeaveConversationResponse {
    private long conversationId;
    private boolean left;

    public LeaveConversationResponse() {
    }

    public LeaveConversationResponse(long conversationId, boolean left) {
        this.conversationId = conversationId;
        this.left = left;
    }

    public long getConversationId() {
        return conversationId;
    }

    public void setConversationId(long conversationId) {
        this.conversationId = conversationId;
    }

    public boolean isLeft() {
        return left;
    }

    public void setLeft(boolean left) {
        this.left = left;
    }
}
