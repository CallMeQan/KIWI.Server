package com.kiwi.server.dto.response;

import java.time.Instant;
import java.util.List;

/**
 * Conversation routing view. encryptedMeta is returned exactly as stored.
 */
public class ConversationResponse {
    private long conversationId;
    private String type;
    private String encryptedMeta;
    private Instant createdAt;
    private List<Long> memberIds;
    private String myRole;
    private long epoch;
    private long lastMsgId;

    public ConversationResponse() {
    }

    public ConversationResponse(long conversationId, String type, String encryptedMeta,
                                Instant createdAt, List<Long> memberIds,
                                String myRole, long epoch, long lastMsgId) {
        this.conversationId = conversationId;
        this.type = type;
        this.encryptedMeta = encryptedMeta;
        this.createdAt = createdAt;
        this.memberIds = memberIds;
        this.myRole = myRole;
        this.epoch = epoch;
        this.lastMsgId = lastMsgId;
    }

    public long getConversationId() {
        return conversationId;
    }

    public void setConversationId(long conversationId) {
        this.conversationId = conversationId;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getEncryptedMeta() {
        return encryptedMeta;
    }

    public void setEncryptedMeta(String encryptedMeta) {
        this.encryptedMeta = encryptedMeta;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public List<Long> getMemberIds() {
        return memberIds;
    }

    public void setMemberIds(List<Long> memberIds) {
        this.memberIds = memberIds;
    }

    public String getMyRole() {
        return myRole;
    }

    public void setMyRole(String myRole) {
        this.myRole = myRole;
    }

    public long getEpoch() {
        return epoch;
    }

    public void setEpoch(long epoch) {
        this.epoch = epoch;
    }

    public long getLastMsgId() {
        return lastMsgId;
    }

    public void setLastMsgId(long lastMsgId) {
        this.lastMsgId = lastMsgId;
    }
}
