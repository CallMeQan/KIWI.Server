package com.kiwi.server.service;

import java.util.Collection;

/**
 * Best-effort realtime notifications. Implementations must never receive or
 * log message content, metadata, or key material.
 */
public interface ConversationEventPublisher {
    void conversationChanged(long conversationId, Collection<Long> memberIds,
                             String reason, long epoch, Long affectedUserId);

    void conversationRemoved(long conversationId, long userId, String reason,
                             long epoch);

    void conversationDeleted(long conversationId, Collection<Long> memberIds);
}
