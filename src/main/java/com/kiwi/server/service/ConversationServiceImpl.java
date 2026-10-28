package com.kiwi.server.service;

import com.kiwi.server.config.Database;
import com.kiwi.server.dao.ConversationDao;
import com.kiwi.server.dao.UserDao;
import com.kiwi.server.exception.ForbiddenException;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.model.Conversation;
import com.kiwi.server.model.ConversationDetails;
import com.kiwi.server.model.ConversationMember;
import com.kiwi.server.model.DirectConversation;
import com.kiwi.server.model.GroupConversation;
import com.kiwi.server.model.User;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ConversationServiceImpl implements ConversationService {
    private static final Logger logger = LoggerFactory.getLogger(ConversationServiceImpl.class);
    private static final int MAX_META_CHARS = 1_000_000;

    private final Database database;
    private final ConversationDao conversationDao;
    private final UserDao userDao;

    public ConversationServiceImpl(Database database, ConversationDao conversationDao,
                                   UserDao userDao) {
        this.database = Objects.requireNonNull(database, "database");
        this.conversationDao = Objects.requireNonNull(conversationDao, "conversationDao");
        this.userDao = Objects.requireNonNull(userDao, "userDao");
    }

    @Override
    public ConversationDetails createDirect(long callerId, long peerId) {
        if (peerId <= 0) {
            throw new ValidationException("peerId must be positive");
        }
        if (peerId == callerId) {
            throw new ValidationException("Cannot create a direct conversation with yourself");
        }

        long low = Math.min(callerId, peerId);
        long high = Math.max(callerId, peerId);
        logger.debug("Creating direct conversation callerId={} peerId={}",
                callerId, peerId);

        return database.inTransaction(connection -> {
            User lowUser = userDao.lockById(low).orElse(null);
            User highUser = userDao.lockById(high).orElse(null);
            requireActive(lowUser);
            requireActive(highUser);

            Conversation existing = conversationDao.findDirectByPair(low, high)
                    .orElse(null);
            if (existing != null) {
                return details(existing, List.of(low, high),
                        ConversationMember.ROLE_MEMBER);
            }

            DirectConversation conversation = conversationDao.insertDirect(low, high);
            conversationDao.addMember(conversation.getConversationId(), low,
                    ConversationMember.ROLE_MEMBER, 0L, 0L);
            conversationDao.addMember(conversation.getConversationId(), high,
                    ConversationMember.ROLE_MEMBER, 0L, 0L);
            return details(conversation, List.of(low, high),
                    ConversationMember.ROLE_MEMBER);
        });
    }

    @Override
    public ConversationDetails createGroup(long callerId, String encryptedMeta) {
        String meta = requireMeta(encryptedMeta);
        logger.debug("Creating group conversation callerId={}", callerId);

        return database.inTransaction(connection -> {
            requireActive(userDao.lockById(callerId).orElse(null));
            GroupConversation conversation = conversationDao.insertGroup(meta);
            conversationDao.addMember(conversation.getConversationId(), callerId,
                    ConversationMember.ROLE_OWNER, 0L, 0L);
            return details(conversation, List.of(callerId),
                    ConversationMember.ROLE_OWNER);
        });
    }

    @Override
    public List<ConversationDetails> list(long callerId) {
        logger.debug("Listing conversations callerId={}", callerId);
        List<Conversation> conversations = conversationDao.findByUserId(callerId);
        List<ConversationDetails> result = new ArrayList<>(conversations.size());
        for (Conversation conversation : conversations) {
            ConversationMember member = conversationDao.findMember(
                    conversation.getConversationId(), callerId).orElse(null);
            if (member == null) {
                logger.warn("Membership row missing while listing conversationId={}",
                        conversation.getConversationId());
                continue;
            }
            result.add(details(conversation,
                    conversationDao.findMemberIds(conversation.getConversationId()),
                    member.getRole()));
        }
        return result;
    }

    @Override
    public ConversationDetails get(long callerId, long conversationId) {
        logger.debug("Getting conversation callerId={} conversationId={}",
                callerId, conversationId);
        Conversation conversation = conversationDao.findById(conversationId)
                .orElseThrow(() -> new NotFoundException("Conversation not found"));
        ConversationMember member = conversationDao.findMember(conversationId, callerId)
                .orElseThrow(() -> new ForbiddenException("Not a conversation member"));
        return details(conversation,
                conversationDao.findMemberIds(conversationId), member.getRole());
    }

    @Override
    public ConversationDetails updateMeta(long callerId, long conversationId,
                                          String encryptedMeta) {
        String meta = requireMeta(encryptedMeta);
        logger.debug("Updating conversation metadata callerId={} conversationId={}",
                callerId, conversationId);

        Conversation conversation = conversationDao.findById(conversationId)
                .orElseThrow(() -> new NotFoundException("Conversation not found"));
        if (!conversation.supportsGroupMetadata()) {
            throw new ValidationException("Direct conversations have no group metadata");
        }
        ConversationMember member = conversationDao.findMember(conversationId, callerId)
                .orElseThrow(() -> new ForbiddenException("Not a conversation member"));
        if (!member.isOwner()) {
            throw new ForbiddenException("Only the group owner can update metadata");
        }

        if (!conversationDao.updateEncryptedMeta(conversationId, meta)) {
            throw new NotFoundException("Conversation not found");
        }
        conversation.setEncryptedMeta(meta);
        return details(conversation,
                conversationDao.findMemberIds(conversationId), member.getRole());
    }

    private static ConversationDetails details(Conversation conversation,
                                               List<Long> memberIds, String role) {
        return new ConversationDetails(conversation, memberIds, role);
    }

    private static void requireActive(User user) {
        if (user == null || user.isDeleted()) {
            throw new NotFoundException("User not found");
        }
    }

    private static String requireMeta(String encryptedMeta) {
        if (encryptedMeta == null || encryptedMeta.isBlank()) {
            throw new ValidationException("encryptedMeta is required");
        }
        if (encryptedMeta.length() > MAX_META_CHARS) {
            throw new ValidationException("encryptedMeta is too large");
        }
        return encryptedMeta;
    }
}
