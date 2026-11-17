package com.kiwi.server.model;

import java.util.List;

/**
 * Service-level aggregate: conversation, its member IDs, and the caller's role.
 */
public final class ConversationDetails {
    private final Conversation conversation;
    private final List<Long> memberIds;
    private final MemberRole myRole;

    public ConversationDetails(Conversation conversation, List<Long> memberIds,
                               MemberRole myRole) {
        this.conversation = conversation;
        this.memberIds = List.copyOf(memberIds);
        this.myRole = myRole;
    }

    public Conversation getConversation() {
        return conversation;
    }

    public List<Long> getMemberIds() {
        return memberIds;
    }

    public MemberRole getMyRole() {
        return myRole;
    }
}
