package com.kiwi.server.service;

import com.kiwi.server.model.Message;

import java.util.Collection;

/**
 * Event sink used until the WebSocket registry is wired in Stage 4.
 */
public final class NoopMessageEventPublisher implements MessageEventPublisher {
    @Override
    public void messageCreated(long conversationId, Collection<Long> memberIds,
                               long senderUserId, Message message) {
    }
}
