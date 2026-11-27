package com.kiwi.server.service;

import java.util.Collection;

public interface ConversationEventPublisher {
    void conversationChanged(long conversationId, Collection<Long> memberIds,
                             String reason, long epoch, Long affectedUserId);

    void conversationRemoved(long conversationId, long userId, String reason,
                             long epoch);

    void conversationDeleted(long conversationId, Collection<Long> memberIds);
}
