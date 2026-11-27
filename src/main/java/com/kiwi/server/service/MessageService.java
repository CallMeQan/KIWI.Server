package com.kiwi.server.service;

import com.kiwi.server.model.MessagePage;
import com.kiwi.server.model.SendResult;

import java.util.UUID;

public interface MessageService {
    SendResult send(long senderId, SendMessageCommand command);

    SendResult send(long senderId, UUID senderConnectionId, SendMessageCommand command);

    MessagePage fetch(long userId, long conversationId, Long since, int limit);

    MessagePage sync(long userId, Long since, int limit);
}
