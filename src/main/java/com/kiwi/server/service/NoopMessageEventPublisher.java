package com.kiwi.server.service;

import com.kiwi.server.model.Message;

import java.util.Collection;
import java.util.UUID;

public final class NoopMessageEventPublisher implements MessageEventPublisher {
    @Override
    public void messageCreated(long conversationId, Collection<Long> memberIds,
                               long senderUserId, UUID senderConnectionId,
                               Message message) {
    }
}
