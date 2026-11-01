package com.kiwi.server.service;

import com.kiwi.server.model.ConversationDetails;

import java.util.List;

public interface ConversationService {
    ConversationDetails createDirect(long callerId, long peerId);

    ConversationDetails createGroup(long callerId, String encryptedMeta);

    List<ConversationDetails> list(long callerId);

    ConversationDetails get(long callerId, long conversationId);

    ConversationDetails updateMeta(long callerId, long conversationId,
                                   String encryptedMeta);

    ConversationDetails addMember(long callerId, long conversationId, long newMemberId);

    boolean leave(long callerId, long conversationId);

    KickResult kick(long callerId, long conversationId, long targetUserId);

    void deleteGroup(long callerId, long conversationId);
}
