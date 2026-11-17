package com.kiwi.server.invite;

import com.kiwi.server.model.MemberRole;
import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import com.kiwi.server.dao.ConversationDao;
import com.kiwi.server.dao.GroupInviteCodeDao;
import com.kiwi.server.exception.ConflictException;
import com.kiwi.server.exception.ForbiddenException;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.model.Conversation;
import com.kiwi.server.model.ConversationDetails;
import com.kiwi.server.model.ConversationMember;
import com.kiwi.server.model.GroupInviteCode;
import com.kiwi.server.service.ConversationEventPublisher;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class GroupInviteServiceImpl implements GroupInviteService {
    private static final Logger logger = LoggerFactory.getLogger(GroupInviteServiceImpl.class);

    private final Database database;
    private final ConversationDao conversationDao;
    private final GroupInviteCodeDao inviteCodeDao;
    private final ConversationEventPublisher eventPublisher;

    public GroupInviteServiceImpl(Database database, ConversationDao conversationDao,
                                  GroupInviteCodeDao inviteCodeDao,
                                  ConversationEventPublisher eventPublisher) {
        this.database = Objects.requireNonNull(database, "database");
        this.conversationDao = Objects.requireNonNull(conversationDao, "conversationDao");
        this.inviteCodeDao = Objects.requireNonNull(inviteCodeDao, "inviteCodeDao");
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher");
    }

    @Override
    public IssuedInvite mint(long callerId, long conversationId, Long expiresInMinutes) {
        long ttl = resolveTtl(expiresInMinutes);
        logger.debug("Minting group invite callerId={} conversationId={} ttlMinutes={}",
                callerId, conversationId, ttl);

        IssuedInvite issued = database.inTransaction(connection -> {
            Conversation conversation = requireLockedConversation(conversationId);
            requireGroup(conversation);
            requireOwner(conversationId, callerId);

            inviteCodeDao.revokeActiveByConversation(conversationId);
            String code = InviteCodeGenerator.generate();
            GroupInviteCode invite = inviteCodeDao.insert(conversationId,
                    InviteCodeGenerator.hash(code), callerId,
                    Instant.now().plus(ttl, ChronoUnit.MINUTES));
            return new IssuedInvite(invite.getInviteId(), code, invite.getExpiresAt());
        });

        logger.info("Minted group invite conversationId={} inviteId={}",
                conversationId, issued.inviteId());
        return issued;
    }

    @Override
    public void revoke(long callerId, long conversationId) {
        logger.debug("Revoking group invite callerId={} conversationId={}",
                callerId, conversationId);

        database.inTransaction(connection -> {
            Conversation conversation = requireLockedConversation(conversationId);
            requireGroup(conversation);
            requireOwner(conversationId, callerId);
            inviteCodeDao.revokeActiveByConversation(conversationId);
            return null;
        });

        logger.info("Revoked group invite conversationId={}", conversationId);
    }

    @Override
    public ConversationDetails join(long callerId, String rawCode) {
        String normalized;
        try {
            normalized = InviteCodeGenerator.normalize(rawCode);
        } catch (IllegalArgumentException e) {
            throw new ValidationException("Invite code is invalid");
        }
        if (!InviteCodeGenerator.hasValidShape(normalized)) {
            throw new ValidationException("Invite code is invalid");
        }
        String codeHash = InviteCodeGenerator.hash(normalized);

        JoinOutcome outcome = database.inTransaction(connection -> {
            GroupInviteCode invite = inviteCodeDao.findByHash(codeHash)
                    .orElseThrow(() -> new NotFoundException("Invite not found"));
            Conversation conversation = requireLockedConversation(
                    invite.getConversationId());
            requireGroup(conversation);

            ConversationMember existing = conversationDao.findMember(
                    invite.getConversationId(), callerId).orElse(null);
            if (existing != null) {
                return new JoinOutcome(details(conversation,
                        conversationDao.findMemberIds(invite.getConversationId()),
                        existing.getRole()), false);
            }

            inviteCodeDao.findActiveByHash(codeHash)
                    .orElseThrow(() -> new NotFoundException("Invite not found"));

            long joinPoint = conversation.getLastMsgId();
            if (!conversationDao.addMember(invite.getConversationId(), callerId,
                    MemberRole.MEMBER, joinPoint)) {
                throw new ConflictException("Already a member");
            }
            long epoch = conversationDao.bumpEpoch(invite.getConversationId());
            conversation.setEpoch(epoch);
            return new JoinOutcome(details(conversation,
                    conversationDao.findMemberIds(invite.getConversationId()),
                    MemberRole.MEMBER), true);
        });

        if (outcome.joined()) {
            eventPublisher.conversationChanged(
                    outcome.details().getConversation().getConversationId(),
                    outcome.details().getMemberIds(), "MEMBER_JOINED",
                    outcome.details().getConversation().getEpoch(), callerId);
            logger.info("Joined group by invite conversationId={} userId={}",
                    outcome.details().getConversation().getConversationId(), callerId);
        }
        return outcome.details();
    }

    private record JoinOutcome(ConversationDetails details, boolean joined) {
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
            throw new ValidationException("Direct conversations do not support invites");
        }
    }

    private static long resolveTtl(Long expiresInMinutes) {
        if (expiresInMinutes == null) {
            return AppConfig.DEFAULT_INVITE_TTL_MIN;
        }
        if (expiresInMinutes < 1 || expiresInMinutes > AppConfig.MAX_INVITE_TTL_MIN) {
            throw new ValidationException("expiresInMinutes must be between 1 and "
                    + AppConfig.MAX_INVITE_TTL_MIN);
        }
        return expiresInMinutes;
    }

    private static ConversationDetails details(Conversation conversation,
                                               List<Long> memberIds, MemberRole role) {
        return new ConversationDetails(conversation, memberIds, role);
    }
}
