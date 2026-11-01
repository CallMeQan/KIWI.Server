package com.kiwi.server.service;

import com.kiwi.server.model.MessagePage;
import com.kiwi.server.model.SendResult;

import java.util.UUID;

public interface MessageService {
    SendResult send(long senderId, SendMessageCommand command);

    /**
     * WebSocket submission variant. {@code senderConnectionId} identifies the
     * originating socket, which is excluded from the push fan-out. HTTP callers
     * pass {@code null}.
     */
    SendResult send(long senderId, UUID senderConnectionId, SendMessageCommand command);

    MessagePage fetch(long userId, long conversationId, Long since, int limit);

    MessagePage sync(long userId, Long since, int limit);
}
