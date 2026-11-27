package com.kiwi.server.model;

public final class GroupConversation extends Conversation {
    public static final String TYPE = "GROUP";

    @Override
    public String getType() {
        return TYPE;
    }

    @Override
    public boolean supportsGroupMetadata() {
        return true;
    }
}
