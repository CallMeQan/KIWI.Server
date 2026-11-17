package com.kiwi.server.service;

import java.util.List;

public final class KickResult {
    private final long conversationId;
    private final List<Long> memberIds;
    private final long epoch;
    private final long removedUserId;

    public KickResult(long conversationId, List<Long> memberIds, long epoch, long removedUserId) {
        this.conversationId = conversationId;
        this.memberIds = memberIds;
        this.epoch = epoch;
        this.removedUserId = removedUserId;
    }

    public long getConversationId() {
        return conversationId;
    }

    public List<Long> getMemberIds() {
        return memberIds;
    }

    public long getEpoch() {
        return epoch;
    }

    public long getRemovedUserId() {
        return removedUserId;
    }
}
