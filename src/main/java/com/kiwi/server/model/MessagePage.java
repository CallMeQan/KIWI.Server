package com.kiwi.server.model;

import java.util.List;

public final class MessagePage {
    private final List<Message> messages;
    private final long nextCursor;
    private final boolean hasMore;

    public MessagePage(List<Message> messages, long nextCursor, boolean hasMore) {
        this.messages = messages;
        this.nextCursor = nextCursor;
        this.hasMore = hasMore;
    }

    public List<Message> getMessages() {
        return messages;
    }

    public long getNextCursor() {
        return nextCursor;
    }

    public boolean hasMore() {
        return hasMore;
    }
}
