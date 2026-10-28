package com.kiwi.server.dao;

import com.kiwi.server.model.Message;

import java.util.List;
import java.util.Optional;

public interface MessageDao {
    Optional<Message> findByClientMsgId(long conversationId, String clientMsgId);

    /**
     * Inserts when the client message ID is new. An empty result means the
     * message already exists.
     */
    Optional<Message> insertIfAbsent(Message message);

    List<Message> findAfter(long conversationId, long afterMessageId, int limit);

    boolean advanceCursor(long conversationId, long userId, long messageId);
}
