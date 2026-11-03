package com.kiwi.server.service;

import com.kiwi.server.config.Database;
import com.kiwi.server.dao.ConversationDao;
import com.kiwi.server.dao.GroupInviteCodeDao;
import com.kiwi.server.dao.UserDao;
import com.kiwi.server.exception.ConflictException;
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
    private final GroupInviteCodeDao inviteCodeDao;
    private final ConversationEventPublisher eventPublisher;

    public ConversationServiceImpl(Database database, ConversationDao conversationDao,
                                   UserDao userDao, GroupInviteCodeDao inviteCodeDao,
                                   ConversationEventPublisher eventPublisher) {
        this.database = Objects.requireNonNull(database, "database");
        this.conversationDao = Objects.requireNonNull(conversationDao, "conversationDao");
        this.userDao = Objects.requireNonNull(userDao, "userDao");
        this.inviteCodeDao = Objects.requireNonNull(inviteCodeDao, "inviteCodeDao");
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher");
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

        ConversationDetails details = database.inTransaction(connection -> {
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
                    ConversationMember.ROLE_MEMBER, 0L);
            conversationDao.addMember(conversation.getConversationId(), high,
                    ConversationMember.ROLE_MEMBER, 0L);
            return details(conversation, List.of(low, high),
                    ConversationMember.ROLE_MEMBER);
        });
        publishChanged(details, "CREATED");
        return details;
    }

    @Override
    public ConversationDetails createGroup(long callerId, String encryptedMeta) {
        String meta = requireMeta(encryptedMeta);
        logger.debug("Creating group conversation callerId={}", callerId);

        ConversationDetails details = database.inTransaction(connection -> {
            requireActive(userDao.lockById(callerId).orElse(null));
            GroupConversation conversation = conversationDao.insertGroup(meta);
            conversationDao.addMember(conversation.getConversationId(), callerId,
                    ConversationMember.ROLE_OWNER, 0L);
            return details(conversation, List.of(callerId),
                    ConversationMember.ROLE_OWNER);
        });
        publishChanged(details, "CREATED");
        return details;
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

        ConversationDetails details = database.inTransaction(connection -> {
            Conversation conversation = requireLockedConversation(conversationId);
            requireGroup(conversation);
            ConversationMember member = conversationDao.findMember(conversationId,
                            callerId)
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
        });

        eventPublisher.conversationChanged(conversationId, details.getMemberIds(), "META",
                details.getConversation().getEpoch(), null);
        return details;
    }

    @Override
    public ConversationDetails addMember(long callerId, long conversationId,
                                         long newMemberId) {
        if (newMemberId <= 0) {
            throw new ValidationException("userId must be positive");
        }
        logger.debug("Adding group member callerId={} conversationId={} userId={}",
                callerId, conversationId, newMemberId);

        ConversationDetails details = database.inTransaction(connection -> {
            Conversation conversation = requireLockedConversation(conversationId);
            requireGroup(conversation);
            ConversationMember caller = conversationDao.findMember(conversationId, callerId)
                    .orElseThrow(() -> new ForbiddenException("Not a conversation member"));
            if (!caller.isOwner()) {
                throw new ForbiddenException("Only the group owner can add members");
            }
            if (conversationDao.findMember(conversationId, newMemberId).isPresent()) {
                throw new ConflictException("Already a member");
            }
            User target = userDao.findById(newMemberId)
                    .filter(candidate -> !candidate.isDeleted())
                    .orElseThrow(() -> new NotFoundException("User not found"));
            boolean added = conversationDao.addMember(conversationId, target.getId(),
                    ConversationMember.ROLE_MEMBER, conversation.getLastMsgId());
            if (!added) {
                throw new ConflictException("Already a member");
            }
            long epoch = conversationDao.bumpEpoch(conversationId);
            conversation.setEpoch(epoch);
            return details(conversation,
                    conversationDao.findMemberIds(conversationId),
                    caller.getRole());
        });

        eventPublisher.conversationChanged(conversationId, details.getMemberIds(),
                "MEMBER_ADDED", details.getConversation().getEpoch(), newMemberId);
        return details;
    }

    @Override
    public boolean leave(long callerId, long conversationId) {
        logger.debug("Leaving conversation callerId={} conversationId={}",
                callerId, conversationId);

        LeaveState state = database.inTransaction(connection -> {
            Conversation conversation = requireLockedConversation(conversationId);
            requireGroup(conversation);
            ConversationMember member = conversationDao.findMember(conversationId, callerId)
                    .orElseThrow(() -> new ForbiddenException("Not a conversation member"));
            List<Long> memberIds = conversationDao.findMemberIds(conversationId);
            if (member.isOwner() && memberIds.size() == 1) {
                if (!conversationDao.deleteById(conversationId)) {
                    throw new NotFoundException("Conversation not found");
                }
                return new LeaveState(List.of(callerId), 0L, true);
            }
            if (member.isOwner()) {
                throw new ForbiddenException(
                        "The owner cannot leave while other members remain");
            }
            if (!conversationDao.removeMember(conversationId, callerId)) {
                throw new ForbiddenException("Not a conversation member");
            }
            long epoch = conversationDao.bumpEpoch(conversationId);
            return new LeaveState(conversationDao.findMemberIds(conversationId),
                    epoch, false);
        });

        if (state.deleted()) {
            eventPublisher.conversationDeleted(conversationId, state.memberIds());
        } else {
            eventPublisher.conversationChanged(conversationId, state.memberIds(),
                    "MEMBER_LEFT", state.epoch(), callerId);
            eventPublisher.conversationRemoved(conversationId, callerId, "LEFT",
                    state.epoch());
        }
        return state.deleted();
    }

    private record LeaveState(List<Long> memberIds, long epoch, boolean deleted) {
    }

    @Override
    public KickResult kick(long callerId, long conversationId, long targetUserId) {
        if (targetUserId <= 0) {
            throw new ValidationException("userId must be positive");
        }
        logger.debug("Kicking member callerId={} conversationId={} targetUserId={}",
                callerId, conversationId, targetUserId);

        KickResult result = database.inTransaction(connection -> {
            Conversation conversation = requireLockedConversation(conversationId);
            requireGroup(conversation);
            ConversationMember caller = conversationDao.findMember(conversationId, callerId)
                    .orElseThrow(() -> new ForbiddenException("Not a conversation member"));
            if (!caller.isOwner()) {
                throw new ForbiddenException("Only the group owner can kick members");
            }
            if (targetUserId == callerId) {
                throw new ValidationException("The owner cannot kick themselves");
            }
            ConversationMember target = conversationDao.findMember(conversationId,
                            targetUserId)
                    .orElseThrow(() -> new NotFoundException("Member not found"));
            if (target.isOwner()) {
                throw new ValidationException("The owner cannot be kicked");
            }
            inviteCodeDao.revokeActiveByConversation(conversationId);
            if (!conversationDao.removeMember(conversationId, targetUserId)) {
                throw new NotFoundException("Member not found");
            }
            long epoch = conversationDao.bumpEpoch(conversationId);
            return new KickResult(conversationId,
                    conversationDao.findMemberIds(conversationId), epoch, targetUserId);
        });

        eventPublisher.conversationChanged(conversationId, result.memberIds(),
                "MEMBER_KICKED", result.epoch(), targetUserId);
        eventPublisher.conversationRemoved(conversationId, targetUserId, "KICKED",
                result.epoch());
        return result;
    }

    @Override
    public void deleteGroup(long callerId, long conversationId) {
        logger.debug("Deleting group callerId={} conversationId={}",
                callerId, conversationId);

        List<Long> formerMembers = database.inTransaction(connection -> {
            Conversation conversation = requireLockedConversation(conversationId);
            requireGroup(conversation);
            ConversationMember caller = conversationDao.findMember(conversationId, callerId)
                    .orElseThrow(() -> new ForbiddenException("Not a conversation member"));
            if (!caller.isOwner()) {
                throw new ForbiddenException("Only the group owner can delete the group");
            }
            List<Long> memberIds = conversationDao.findMemberIds(conversationId);
            if (!conversationDao.deleteById(conversationId)) {
                throw new NotFoundException("Conversation not found");
            }
            return memberIds;
        });

        eventPublisher.conversationDeleted(conversationId, formerMembers);
    }

    private Conversation requireLockedConversation(long conversationId) {
        if (!conversationDao.lockConversation(conversationId)) {
            throw new NotFoundException("Conversation not found");
        }
        return conversationDao.findById(conversationId)
                .orElseThrow(() -> new NotFoundException("Conversation not found"));
    }

    private static void requireGroup(Conversation conversation) {
        if (!conversation.supportsGroupMetadata()) {
            throw new ValidationException("Direct conversations do not support this operation");
        }
    }

    private void publishChanged(ConversationDetails details, String reason) {
        eventPublisher.conversationChanged(
                details.getConversation().getConversationId(),
                details.getMemberIds(), reason,
                details.getConversation().getEpoch(), null);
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
