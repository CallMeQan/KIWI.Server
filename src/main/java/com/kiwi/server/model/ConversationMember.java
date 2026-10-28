package com.kiwi.server.model;

import java.time.Instant;

/**
 * Membership row plus per-member delivery state.
 */
public class ConversationMember {
    public static final String ROLE_OWNER = "OWNER";
    public static final String ROLE_MEMBER = "MEMBER";

    private long conversationId;
    private long userId;
    private String role;
    private Instant joinedAt;
    private long lastDeliveredMsgId;
    private long historyFloorMsgId;
    private Instant lastReadAt;

    public long getConversationId() {
        return conversationId;
    }

    public void setConversationId(long conversationId) {
        this.conversationId = conversationId;
    }

    public long getUserId() {
        return userId;
    }

    public void setUserId(long userId) {
        this.userId = userId;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public boolean isOwner() {
        return ROLE_OWNER.equals(role);
    }

    public Instant getJoinedAt() {
        return joinedAt;
    }

    public void setJoinedAt(Instant joinedAt) {
        this.joinedAt = joinedAt;
    }

    public long getLastDeliveredMsgId() {
        return lastDeliveredMsgId;
    }

    public void setLastDeliveredMsgId(long lastDeliveredMsgId) {
        this.lastDeliveredMsgId = lastDeliveredMsgId;
    }

    public long getHistoryFloorMsgId() {
        return historyFloorMsgId;
    }

    public void setHistoryFloorMsgId(long historyFloorMsgId) {
        this.historyFloorMsgId = historyFloorMsgId;
    }

    public Instant getLastReadAt() {
        return lastReadAt;
    }

    public void setLastReadAt(Instant lastReadAt) {
        this.lastReadAt = lastReadAt;
    }
}
