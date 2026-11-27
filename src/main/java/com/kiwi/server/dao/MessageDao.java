package com.kiwi.server.dao;

import com.kiwi.server.model.Message;

import java.util.List;
import java.util.Optional;

public interface MessageDao {
    Optional<Message> findByClientMsgId(long conversationId, long senderId,
                                        Long recipientId, String clientMsgId);

    Optional<Message> insertIfAbsent(Message message);

    List<Message> findAfter(long conversationId, long viewerUserId,
                            long afterMessageId, int limit);

    List<Message> findSyncAfter(long userId, long afterMessageId, int limit);
}
