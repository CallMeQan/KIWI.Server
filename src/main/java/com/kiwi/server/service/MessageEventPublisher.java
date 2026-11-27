package com.kiwi.server.service;

import com.kiwi.server.model.Message;

import java.util.Collection;
import java.util.UUID;

public interface MessageEventPublisher {
    void messageCreated(long conversationId, Collection<Long> memberIds,
                        long senderUserId, UUID senderConnectionId, Message message);
}
