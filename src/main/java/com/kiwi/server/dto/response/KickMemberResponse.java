package com.kiwi.server.dto.response;

import java.util.List;

public class KickMemberResponse {
    private long conversationId;
    private List<Long> memberIds;
    private long epoch;
    private long removedUserId;

    public KickMemberResponse() {
    }

    public KickMemberResponse(long conversationId, List<Long> memberIds,
                              long epoch, long removedUserId) {
        this.conversationId = conversationId;
        this.memberIds = memberIds;
        this.epoch = epoch;
        this.removedUserId = removedUserId;
    }

    public long getConversationId() {
        return conversationId;
    }

    public void setConversationId(long conversationId) {
        this.conversationId = conversationId;
    }

    public List<Long> getMemberIds() {
        return memberIds;
    }

    public void setMemberIds(List<Long> memberIds) {
        this.memberIds = memberIds;
    }

    public long getEpoch() {
        return epoch;
    }

    public void setEpoch(long epoch) {
        this.epoch = epoch;
    }

    public long getRemovedUserId() {
        return removedUserId;
    }

    public void setRemovedUserId(long removedUserId) {
        this.removedUserId = removedUserId;
    }
}
