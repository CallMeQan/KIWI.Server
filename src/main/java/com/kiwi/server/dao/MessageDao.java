package com.kiwi.server.dao;

import com.kiwi.server.model.Message;

import java.util.List;
import java.util.Optional;

public interface MessageDao {
    Optional<Message> findByClientMsgId(long conversationId, long senderId,
                                        Long recipientId, String clientMsgId);

    /**
     * Inserts when the client message ID is new. An empty result means the
     * message already exists.
     */
    Optional<Message> insertIfAbsent(Message message);

    /**
     * Per-conversation history read. SENDER_KEY rows addressed to another
     * member are never returned.
     */
    List<Message> findAfter(long conversationId, long viewerUserId,
                            long afterMessageId, int limit);

    /**
     * Global sync stream across every conversation the user belongs to.
     */
    List<Message> findSyncAfter(long userId, long afterMessageId, int limit);
}
