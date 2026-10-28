package com.kiwi.server.service;

import com.kiwi.server.model.MessagePage;
import com.kiwi.server.model.SendResult;

import java.util.UUID;

public interface MessageService {
    SendResult send(long senderId, SendMessageCommand command);

    /**
     * WebSocket submission variant. The originating socket is excluded from
     * the push fan-out.
     */
    SendResult send(long senderId, UUID senderSessionId, SendMessageCommand command);

    MessagePage fetch(long userId, long conversationId, Long since, int limit);

    void advanceCursor(long userId, long conversationId, long messageId);
}
