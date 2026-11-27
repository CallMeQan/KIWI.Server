package com.kiwi.server.dao;

import com.kiwi.server.model.MemberRole;
import com.kiwi.server.model.Conversation;
import com.kiwi.server.model.ConversationMember;
import com.kiwi.server.model.DirectConversation;
import com.kiwi.server.model.GroupConversation;

import java.util.List;
import java.util.Optional;

public interface ConversationDao {
    DirectConversation insertDirect(long lowUserId, long highUserId);

    GroupConversation insertGroup(String encryptedMeta);

    Optional<Conversation> findById(long conversationId);

    List<Conversation> findByUserId(long userId);

    Optional<Conversation> findDirectByPair(long lowUserId, long highUserId);

    boolean lockConversation(long conversationId);

    boolean addMember(long conversationId, long userId, MemberRole role,
                      long historyFloorMsgId);

    long bumpEpoch(long conversationId);

    boolean removeMember(long conversationId, long userId);

    boolean isMember(long conversationId, long userId);

    Optional<ConversationMember> findMember(long conversationId, long userId);

    List<Long> findMemberIds(long conversationId);

    List<Long> findMemberIdsWithHistoryFloorBelow(long conversationId, long messageId);

    List<ConversationMember> findMembers(long conversationId);

    boolean updateEncryptedMeta(long conversationId, String encryptedMeta);

    boolean advanceLastMsgId(long conversationId, long messageId);

    boolean deleteById(long conversationId);
}
