package com.kiwi.server.dto;

import java.util.List;

public class KickMemberResponse {
    private long conversationId;
    private List<Long> memberIds;
    private boolean inviteRevoked;

    public KickMemberResponse() {
    }

    public KickMemberResponse(long conversationId, List<Long> memberIds,
                              boolean inviteRevoked) {
        this.conversationId = conversationId;
        this.memberIds = memberIds;
        this.inviteRevoked = inviteRevoked;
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

    public boolean isInviteRevoked() {
        return inviteRevoked;
    }

    public void setInviteRevoked(boolean inviteRevoked) {
        this.inviteRevoked = inviteRevoked;
    }
}
