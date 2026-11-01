package com.kiwi.server.service;

import java.util.Collection;

public final class NoopConversationEventPublisher implements ConversationEventPublisher {
    @Override
    public void conversationChanged(long conversationId, Collection<Long> memberIds,
                                    String reason, long epoch, Long affectedUserId) {
    }

    @Override
    public void conversationRemoved(long conversationId, long userId, String reason,
                                    long epoch) {
    }

    @Override
    public void conversationDeleted(long conversationId, Collection<Long> memberIds) {
    }
}
