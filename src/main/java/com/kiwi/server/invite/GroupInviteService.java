package com.kiwi.server.invite;

public interface GroupInviteService {
    IssuedInvite mint(long callerId, long conversationId, Long expiresInMinutes);

    void revoke(long callerId, long conversationId);
}
