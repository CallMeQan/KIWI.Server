package com.kiwi.server.invite;

import com.kiwi.server.config.Database;
import com.kiwi.server.dao.ConversationDao;
import com.kiwi.server.dao.GroupInviteCodeDao;
import com.kiwi.server.exception.ForbiddenException;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.model.Conversation;
import com.kiwi.server.model.ConversationDetails;
import com.kiwi.server.model.ConversationMember;
import com.kiwi.server.model.GroupInviteCode;
import com.kiwi.server.service.ConversationEventPublisher;

import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class GroupInviteServiceImpl implements GroupInviteService {
    private static final Logger logger = LoggerFactory.getLogger(GroupInviteServiceImpl.class);
    private static final String INVITE_NOT_FOUND = "Invite not found";

    private final Database database;
    private final ConversationDao conversationDao;
    private final GroupInviteCodeDao inviteCodeDao;
    private final ConversationEventPublisher eventPublisher;
    private final long ttlMinutes;

    public GroupInviteServiceImpl(Database database, ConversationDao conversationDao,
                                  GroupInviteCodeDao inviteCodeDao,
                                  ConversationEventPublisher eventPublisher,
                                  long ttlMinutes) {
        this.database = Objects.requireNonNull(database, "database");
        this.conversationDao = Objects.requireNonNull(conversationDao, "conversationDao");
        this.inviteCodeDao = Objects.requireNonNull(inviteCodeDao, "inviteCodeDao");
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher");
        if (ttlMinutes <= 0) {
            throw new IllegalArgumentException("Invite TTL must be positive");
        }
        this.ttlMinutes = ttlMinutes;
    }

    @Override
    public IssuedInvite mint(long callerId, long conversationId) {
        logger.debug("Minting group invite callerId={} conversationId={}",
                callerId, conversationId);

        IssuedInvite issued = database.inTransaction(connection -> {
            Conversation conversation = requireLockedConversation(conversationId);
            requireGroup(conversation);
            requireOwner(conversationId, callerId);

            inviteCodeDao.revokeActiveByConversation(conversationId);
            String code = InviteCodeGenerator.generate();
            GroupInviteCode invite = inviteCodeDao.insert(conversationId,
                    InviteCodeGenerator.hash(code), callerId, ttlMinutes);
            return new IssuedInvite(invite.getInviteId(), code, invite.getExpiresAt());
        });

        logger.info("Minted group invite conversationId={} inviteId={}",
                conversationId, issued.inviteId());
        return issued;
    }

    @Override
    public ConversationDetails join(long callerId, String rawCode) {
        String normalized;
        try {
            normalized = InviteCodeGenerator.normalize(rawCode);
        } catch (IllegalArgumentException e) {
            throw new ValidationException("Invite code is required");
        }
        String codeHash = InviteCodeGenerator.hash(normalized);

        ConversationDetails details = database.inTransaction(connection -> {
            GroupInviteCode invite = inviteCodeDao.findByHash(codeHash)
                    .orElseThrow(() -> new NotFoundException(INVITE_NOT_FOUND));
            Conversation conversation = requireLockedConversation(
                    invite.getConversationId());
            requireGroup(conversation);

            ConversationMember existing = conversationDao.findMember(
                    invite.getConversationId(), callerId).orElse(null);
            if (existing != null) {
                return details(conversation,
                        conversationDao.findMemberIds(invite.getConversationId()),
                        existing.getRole());
            }

            if (inviteCodeDao.findActiveByHash(codeHash).isEmpty()) {
                throw new NotFoundException(INVITE_NOT_FOUND);
            }

            long joinPoint = conversation.getLastMsgId();
            boolean added = conversationDao.addMember(invite.getConversationId(), callerId,
                    ConversationMember.ROLE_MEMBER, joinPoint, joinPoint);
            if (!added) {
                throw new NotFoundException(INVITE_NOT_FOUND);
            }
            return details(conversation,
                    conversationDao.findMemberIds(invite.getConversationId()),
                    ConversationMember.ROLE_MEMBER);
        });

        eventPublisher.conversationChanged(details.getConversation().getConversationId(),
                details.getMemberIds(), "MEMBER_JOINED");
        logger.info("Joined group conversationId={} userId={}",
                details.getConversation().getConversationId(), callerId);
        return details;
    }

    @Override
    public void revoke(long callerId, long conversationId) {
        logger.debug("Revoking group invite callerId={} conversationId={}",
                callerId, conversationId);

        List<Long> memberIds = database.inTransaction(connection -> {
            Conversation conversation = requireLockedConversation(conversationId);
            requireGroup(conversation);
            requireOwner(conversationId, callerId);
            inviteCodeDao.revokeActiveByConversation(conversationId);
            return conversationDao.findMemberIds(conversationId);
        });

        eventPublisher.conversationChanged(conversationId, memberIds, "INVITE_REVOKED");
        logger.info("Revoked group invite conversationId={}", conversationId);
    }

    private Conversation requireLockedConversation(long conversationId) {
        if (!conversationDao.lockConversation(conversationId)) {
            throw new NotFoundException("Conversation not found");
        }
        return conversationDao.findById(conversationId)
                .orElseThrow(() -> new NotFoundException("Conversation not found"));
    }

    private void requireOwner(long conversationId, long callerId) {
        ConversationMember member = conversationDao.findMember(conversationId, callerId)
                .orElseThrow(() -> new ForbiddenException("Not a conversation member"));
        if (!member.isOwner()) {
            throw new ForbiddenException("Only the group owner can manage invites");
        }
    }

    private static void requireGroup(Conversation conversation) {
        if (!conversation.supportsGroupMetadata()) {
            throw new ValidationException("Invites are available only for groups");
        }
    }

    private static ConversationDetails details(Conversation conversation,
                                               List<Long> memberIds, String role) {
        return new ConversationDetails(conversation, memberIds, role);
    }
}
