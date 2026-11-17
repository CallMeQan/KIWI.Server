package com.kiwi.server.service;

import com.kiwi.server.config.Database;
import com.kiwi.server.dao.ConversationDao;
import com.kiwi.server.dao.MessageDao;
import com.kiwi.server.exception.ForbiddenException;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.exception.ConflictException;
import com.kiwi.server.model.Conversation;
import com.kiwi.server.model.ConversationMember;
import com.kiwi.server.model.Message;
import com.kiwi.server.model.MessagePage;
import com.kiwi.server.model.SendResult;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MessageServiceImpl implements MessageService {
    private static final Logger logger = LoggerFactory.getLogger(MessageServiceImpl.class);
    private static final int MAX_CIPHERTEXT_CHARS = 1_000_000;
    private static final int MAX_IV_CHARS = 64;
    private static final int MAX_CLIENT_MSG_ID_CHARS = 64;
    private static final int MAX_LIMIT = 1000;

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
        this.database = database;
        this.conversationDao = conversationDao;
        this.messageDao = messageDao;
        this.eventPublisher = eventPublisher;
    }

    @Override
    public SendResult send(long senderId, SendMessageCommand command) {
        return send(senderId, null, command);
    }

    @Override
    public SendResult send(long senderId, UUID senderConnectionId,
                           SendMessageCommand command) {
        validate(command);

        SendOutcome outcome = database.inTransaction(connection -> {
            if (!conversationDao.lockConversation(command.getConversationId())) {
                throw new NotFoundException("Conversation not found");
            }
            ConversationMember member = conversationDao.findMember(
                            command.getConversationId(), senderId)
                    .orElseThrow(() -> new ForbiddenException("Not a conversation member"));
            Conversation conversation = conversationDao.findById(command.getConversationId())
                    .orElseThrow(() -> new NotFoundException("Conversation not found"));

            Long epoch = validateEpoch(conversation, command);
            validateRecipient(conversation, senderId, command);

            Message message = new Message();
            message.setConversationId(command.getConversationId());
            message.setSenderId(senderId);
            message.setRecipientId(command.getRecipientId());
            message.setEpoch(epoch);
            message.setCiphertext(command.getCiphertext());
            message.setIv(command.getIv());
            message.setMessageType(command.getMessageType());
            message.setClientMsgId(command.getClientMsgId());

            Optional<Message> inserted = messageDao.insertIfAbsent(message);
            if (inserted.isPresent()) {
                if (!conversationDao.advanceLastMsgId(command.getConversationId(),
                        message.getMessageId())) {
                    throw new NotFoundException("Conversation not found");
                }
                List<Long> recipients = conversationDao
                        .findMemberIdsWithHistoryFloorBelow(command.getConversationId(),
                                message.getMessageId());
                return new SendOutcome(new SendResult(message, false), recipients);
            }

            Message existing = messageDao.findByClientMsgId(command.getConversationId(),
                            senderId, command.getRecipientId(), command.getClientMsgId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Duplicate message row is missing"));
            return new SendOutcome(new SendResult(existing, true), List.of());
        });

        SendResult result = outcome.getResult();
        if (!result.isDuplicate()) {
            try {
                eventPublisher.messageCreated(result.getMessage().getConversationId(),
                        outcome.getRecipientIds(), senderId, senderConnectionId,
                        result.getMessage());
            } catch (RuntimeException e) {
                logger.warn("Message push failed conversationId={} messageId={}",
                        result.getMessage().getConversationId(),
                        result.getMessage().getMessageId());
            }
        }
        return result;
    }

    private static final class SendOutcome {
        private final SendResult result;
        private final List<Long> recipientIds;

        public SendOutcome(SendResult result, List<Long> recipientIds) {
            this.result = result;
            this.recipientIds = recipientIds;
        }

        public SendResult getResult() {
            return result;
        }

        public List<Long> getRecipientIds() {
            return recipientIds;
        }
    }

    @Override
    public MessagePage sync(long userId, Long since, int limit) {
        if (since != null && since < 0) {
            throw new ValidationException("since must not be negative");
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new ValidationException("limit must be between 1 and " + MAX_LIMIT);
        }
        long cursor = since == null ? 0L : since;
        List<Message> rows = messageDao.findSyncAfter(userId, cursor, limit + 1);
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

        long requested = since != null ? since : 0L;
        long cursor = Math.max(requested, member.getHistoryFloorMsgId());
        List<Message> rows = messageDao.findAfter(conversationId, userId, cursor, limit + 1);
        boolean hasMore = rows.size() > limit;
        if (hasMore) {
            rows = rows.subList(0, limit);
        }
        long nextCursor = rows.isEmpty()
                ? cursor
                : rows.get(rows.size() - 1).getMessageId();
        return new MessagePage(List.copyOf(rows), nextCursor, hasMore);
    }

    private Long validateEpoch(Conversation conversation, SendMessageCommand command) {
        if (!conversation.supportsGroupMetadata()) {
            return null;
        }
        if (command.getEpoch() == null || command.getEpoch() < 0
                || command.getEpoch() > conversation.getEpoch()) {
            throw new ConflictException("Message epoch is ahead of the conversation");
        }
        return command.getEpoch();
    }

    private void validateRecipient(Conversation conversation, long senderId,
                                   SendMessageCommand command) {
        if (!command.getMessageType().isAddressedToOneRecipient()) {
            if (command.getRecipientId() != null) {
                throw new ValidationException(
                        "recipientId is only allowed for SENDER_KEY messages");
            }
            return;
        }
        if (!conversation.supportsGroupMetadata()) {
            throw new ValidationException("Sender key packages belong to group conversations");
        }
        if (command.getRecipientId() == null) {
            throw new ValidationException("recipientId is required for SENDER_KEY messages");
        }
        if (command.getRecipientId() == senderId) {
            throw new ValidationException("A sender key package cannot target its sender");
        }
        if (conversationDao.findMember(command.getConversationId(),
                command.getRecipientId()).isEmpty()) {
            throw new ForbiddenException("Recipient is not a conversation member");
        }
    }

    private static void validate(SendMessageCommand command) {
        if (command.getConversationId() <= 0) {
            throw new ValidationException("conversationId must be positive");
        }
        if (command.getCiphertext() == null || command.getCiphertext().isBlank()) {
            throw new ValidationException("ciphertext is required");
        }
        if (command.getCiphertext().length() > MAX_CIPHERTEXT_CHARS) {
            throw new ValidationException("ciphertext is too large");
        }
        if (command.getIv() == null || command.getIv().isBlank()) {
            throw new ValidationException("iv is required");
        }
        if (command.getIv().length() > MAX_IV_CHARS) {
            throw new ValidationException("iv is too large");
        }
        if (command.getMessageType() == null) {
            throw new ValidationException("Invalid messageType");
        }
        if (command.getClientMsgId() == null || command.getClientMsgId().isBlank()
                || command.getClientMsgId().length() > MAX_CLIENT_MSG_ID_CHARS) {
            throw new ValidationException("clientMsgId must be 1 to "
                    + MAX_CLIENT_MSG_ID_CHARS + " characters");
        }
    }
}
