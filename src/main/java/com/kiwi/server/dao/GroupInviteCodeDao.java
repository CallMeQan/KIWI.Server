package com.kiwi.server.dao;

import com.kiwi.server.model.GroupInviteCode;

import java.time.Instant;
import java.util.Optional;

public interface GroupInviteCodeDao {
    GroupInviteCode insert(long conversationId, String codeHash, long createdBy,
                           Instant expiresAt);

    Optional<GroupInviteCode> findByHash(String codeHash);

    Optional<GroupInviteCode> findActiveByHash(String codeHash);

    boolean revokeActiveByConversation(long conversationId);
}
