package com.kiwi.server.dto.response;

import java.util.List;

public class MessagePageResponse {
    private List<MessageResponse> messages;
    private long nextCursor;
    private boolean hasMore;

    public MessagePageResponse() {
    }

    public MessagePageResponse(List<MessageResponse> messages, long nextCursor,
                               boolean hasMore) {
        this.messages = messages;
        this.nextCursor = nextCursor;
        this.hasMore = hasMore;
    }

    public List<MessageResponse> getMessages() {
        return messages;
    }

    public void setMessages(List<MessageResponse> messages) {
        this.messages = messages;
    }

    public long getNextCursor() {
        return nextCursor;
    }

    public void setNextCursor(long nextCursor) {
        this.nextCursor = nextCursor;
    }

    public boolean isHasMore() {
        return hasMore;
    }

    public void setHasMore(boolean hasMore) {
        this.hasMore = hasMore;
    }
}
