package com.kiwi.server.service;

import java.util.Collection;

/**
 * Event sink used until the WebSocket registry is wired in Stage 4.
 */
public final class NoopConversationEventPublisher implements ConversationEventPublisher {
    @Override
    public void conversationChanged(long conversationId, Collection<Long> memberIds,
                                    String reason) {
    }

    @Override
    public void conversationRemoved(long conversationId, long userId, String reason) {
    }

    @Override
    public void conversationDeleted(long conversationId, Collection<Long> memberIds) {
    }
}
