package com.kiwi.server.service;

import com.kiwi.server.config.Database;
import com.kiwi.server.dao.ConversationDao;
import com.kiwi.server.dao.MessageDao;
import com.kiwi.server.exception.ForbiddenException;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.model.ConversationMember;
import com.kiwi.server.model.Message;
import com.kiwi.server.model.MessagePage;
import com.kiwi.server.model.SendResult;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MessageServiceImpl implements MessageService {
    private static final Logger logger = LoggerFactory.getLogger(MessageServiceImpl.class);
    private static final int MAX_CIPHERTEXT_CHARS = 1_000_000;
    private static final int MAX_IV_CHARS = 64;
    private static final int MAX_CLIENT_MSG_ID_CHARS = 64;
    private static final int MAX_LIMIT = 500;
    private static final List<String> MESSAGE_TYPES =
            List.of("TEXT", "FILE_KEY", "SENDER_KEY_DIST");

    private final Database database;
    private final ConversationDao conversationDao;
    private final MessageDao messageDao;
    private final MessageEventPublisher eventPublisher;

    public MessageServiceImpl(Database database, ConversationDao conversationDao,
                              MessageDao messageDao) {
        this(database, conversationDao, messageDao, new NoopMessageEventPublisher());
    }

    public MessageServiceImpl(Database database, ConversationDao conversationDao,
                              MessageDao messageDao, MessageEventPublisher eventPublisher) {
        this.database = Objects.requireNonNull(database, "database");
        this.conversationDao = Objects.requireNonNull(conversationDao, "conversationDao");
        this.messageDao = Objects.requireNonNull(messageDao, "messageDao");
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher");
    }

    @Override
    public SendResult send(long senderId, SendMessageCommand command) {
        return send(senderId, null, command);
    }

    @Override
    public SendResult send(long senderId, UUID senderSessionId,
                           SendMessageCommand command) {
        Objects.requireNonNull(command, "command");
        validate(command);

        SendResult result = database.inTransaction(connection -> {
            if (!conversationDao.lockConversation(command.conversationId())) {
                throw new NotFoundException("Conversation not found");
            }
            ConversationMember member = conversationDao.findMember(
                            command.conversationId(), senderId)
                    .orElseThrow(() -> new ForbiddenException("Not a conversation member"));

            Message message = new Message();
            message.setConversationId(command.conversationId());
            message.setCiphertext(command.ciphertext());
            message.setIv(command.iv());
            message.setMessageType(command.messageType());
            message.setClientMsgId(command.clientMsgId());

            Optional<Message> inserted = messageDao.insertIfAbsent(message);
            if (inserted.isPresent()) {
                if (!conversationDao.advanceLastMsgId(command.conversationId(),
                        message.getMessageId())) {
                    throw new NotFoundException("Conversation not found");
                }
                return new SendResult(message, false);
            }

            Message existing = messageDao.findByClientMsgId(command.conversationId(),
                            command.clientMsgId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Duplicate message row is missing"));
            logger.debug("Duplicate message conversationId={} messageId={}",
                    command.conversationId(), existing.getMessageId());
            return new SendResult(existing, true);
        });

        if (!result.duplicate()) {
            try {
                List<Long> memberIds = conversationDao.findMemberIds(
                        result.message().getConversationId());
                eventPublisher.messageCreated(result.message().getConversationId(),
                        memberIds, senderId, senderSessionId, result.message());
            } catch (RuntimeException e) {
                logger.warn("Message push failed conversationId={} messageId={}",
                        result.message().getConversationId(),
                        result.message().getMessageId());
            }
        }
        return result;
    }

    @Override
    public MessagePage fetch(long userId, long conversationId, Long since, int limit) {
        if (conversationId <= 0) {
            throw new ValidationException("Invalid conversation ID");
        }
        if (since != null && since < 0) {
            throw new ValidationException("since must not be negative");
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new ValidationException("limit must be between 1 and " + MAX_LIMIT);
        }

        conversationDao.findById(conversationId)
                .orElseThrow(() -> new NotFoundException("Conversation not found"));
        ConversationMember member = conversationDao.findMember(conversationId, userId)
                .orElseThrow(() -> new ForbiddenException("Not a conversation member"));

        long requested = since != null ? since : member.getLastDeliveredMsgId();
        long cursor = Math.max(requested, member.getHistoryFloorMsgId());
        List<Message> rows = messageDao.findAfter(conversationId, cursor, limit + 1);
        boolean hasMore = rows.size() > limit;
        if (hasMore) {
            rows = rows.subList(0, limit);
        }
        long nextCursor = rows.isEmpty()
                ? cursor
                : rows.get(rows.size() - 1).getMessageId();
        return new MessagePage(List.copyOf(rows), nextCursor, hasMore);
    }

    @Override
    public void advanceCursor(long userId, long conversationId, long messageId) {
        if (messageId < 0) {
            return;
        }
        if (!messageDao.advanceCursor(conversationId, userId, messageId)) {
            logger.debug("Cursor advance found no membership conversationId={} userId={}",
                    conversationId, userId);
        }
    }

    private static void validate(SendMessageCommand command) {
        if (command.conversationId() <= 0) {
            throw new ValidationException("conversationId must be positive");
        }
        if (command.ciphertext() == null || command.ciphertext().isBlank()) {
            throw new ValidationException("ciphertext is required");
        }
        if (command.ciphertext().length() > MAX_CIPHERTEXT_CHARS) {
            throw new ValidationException("ciphertext is too large");
        }
        if (command.iv() == null || command.iv().isBlank()) {
            throw new ValidationException("iv is required");
        }
        if (command.iv().length() > MAX_IV_CHARS) {
            throw new ValidationException("iv is too large");
        }
        if (command.messageType() == null
                || !MESSAGE_TYPES.contains(command.messageType())) {
            throw new ValidationException("Invalid messageType");
        }
        if (command.clientMsgId() == null || command.clientMsgId().isBlank()
                || command.clientMsgId().length() > MAX_CLIENT_MSG_ID_CHARS) {
            throw new ValidationException("clientMsgId must be 1 to "
                    + MAX_CLIENT_MSG_ID_CHARS + " characters");
        }
    }
}
