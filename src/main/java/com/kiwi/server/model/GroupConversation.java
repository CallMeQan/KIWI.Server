package com.kiwi.server.model;

/**
 * Group conversation. Name, roster, and keys live inside encryptedMeta.
 */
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
