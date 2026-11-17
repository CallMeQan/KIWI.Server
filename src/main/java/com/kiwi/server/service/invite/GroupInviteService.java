package com.kiwi.server.service.invite;

import com.kiwi.server.model.ConversationDetails;

public interface GroupInviteService {
    IssuedInvite mint(long callerId, long conversationId, Long expiresInMinutes);

    void revoke(long callerId, long conversationId);

    ConversationDetails join(long callerId, String rawCode);
}
