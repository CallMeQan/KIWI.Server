package com.kiwi.server.service;

import com.kiwi.server.model.MessagePage;
import com.kiwi.server.model.SendResult;

public interface MessageService {
    SendResult send(long senderId, SendMessageCommand command);

    MessagePage fetch(long userId, long conversationId, Long since, int limit);

    void advanceCursor(long userId, long conversationId, long messageId);
}
