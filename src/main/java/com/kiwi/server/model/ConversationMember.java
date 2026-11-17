package com.kiwi.server.model;

import java.time.Instant;

/**
 * Membership row plus per-member delivery state.
 */
public class ConversationMember {

    private long conversationId;
    private long userId;
    private MemberRole role;
    private Instant joinedAt;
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

    public MemberRole getRole() {
        return role;
    }

    public void setRole(MemberRole role) {
        this.role = role;
    }

    public boolean isOwner() {
        return role == MemberRole.OWNER;
    }

    public Instant getJoinedAt() {
        return joinedAt;
    }

    public void setJoinedAt(Instant joinedAt) {
        this.joinedAt = joinedAt;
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
