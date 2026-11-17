package com.kiwi.server.dto;

import com.kiwi.server.model.MessageType;
import com.kiwi.server.model.Message;
import com.kiwi.server.model.SendResult;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/**
 * WebSocket envelope. Null fields are omitted on the wire.
 */
public class WsEnvelope {
    private String type;
    private Long conversationId;
    private Long messageId;
    private Long sequence;
    private Long senderId;
    private Long recipientId;
    private Long epoch;
    private String clientMsgId;
    private String ciphertext;
    private String iv;
    private String messageType;
    private Instant createdAt;
    private Boolean duplicate;
    private String error;
    private String reason;
    private Long affectedUserId;
    private Long userId;
    private List<Long> memberIds;

    public static WsEnvelope ping() {
        WsEnvelope envelope = new WsEnvelope();
        envelope.type = "PING";
        return envelope;
    }

    public static WsEnvelope pong() {
        WsEnvelope envelope = new WsEnvelope();
        envelope.type = "PONG";
        return envelope;
    }

    public static WsEnvelope message(Message message) {
        WsEnvelope envelope = new WsEnvelope();
        envelope.type = "MESSAGE";
        envelope.conversationId = message.getConversationId();
        envelope.messageId = message.getMessageId();
        envelope.sequence = message.getMessageId();
        envelope.senderId = message.getSenderId();
        envelope.recipientId = message.getRecipientId();
        envelope.epoch = message.getEpoch();
        envelope.clientMsgId = message.getClientMsgId();
        envelope.ciphertext = message.getCiphertext();
        envelope.iv = message.getIv();
        envelope.messageType = message.getMessageType() == null ? null : message.getMessageType().name();
        envelope.createdAt = message.getCreatedAt();
        return envelope;
    }

    public static WsEnvelope ack(SendResult result) {
        WsEnvelope envelope = new WsEnvelope();
        envelope.type = "ACK";
        envelope.conversationId = result.getMessage().getConversationId();
        envelope.messageId = result.getMessage().getMessageId();
        envelope.sequence = result.getMessage().getMessageId();
        envelope.clientMsgId = result.getMessage().getClientMsgId();
        envelope.createdAt = result.getMessage().getCreatedAt();
        envelope.duplicate = result.isDuplicate();
        return envelope;
    }

    public static WsEnvelope error(String error, String clientMsgId) {
        WsEnvelope envelope = new WsEnvelope();
        envelope.type = "ERROR";
        envelope.error = error;
        envelope.clientMsgId = clientMsgId;
        return envelope;
    }

    public static WsEnvelope changed(long conversationId, Collection<Long> memberIds,
                                     String reason, long epoch, Long affectedUserId) {
        WsEnvelope envelope = new WsEnvelope();
        envelope.type = "CONVERSATION_CHANGED";
        envelope.conversationId = conversationId;
        envelope.memberIds = List.copyOf(memberIds);
        envelope.reason = reason;
        envelope.epoch = epoch;
        envelope.affectedUserId = affectedUserId;
        return envelope;
    }

    public static WsEnvelope removed(long conversationId, long userId, String reason,
                                     long epoch) {
        WsEnvelope envelope = new WsEnvelope();
        envelope.type = "CONVERSATION_REMOVED";
        envelope.conversationId = conversationId;
        envelope.userId = userId;
        envelope.reason = reason;
        envelope.epoch = epoch;
        return envelope;
    }

    public static WsEnvelope deleted(long conversationId) {
        WsEnvelope envelope = new WsEnvelope();
        envelope.type = "CONVERSATION_DELETED";
        envelope.conversationId = conversationId;
        return envelope;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public Long getConversationId() {
        return conversationId;
    }

    public void setConversationId(Long conversationId) {
        this.conversationId = conversationId;
    }

    public Long getMessageId() {
        return messageId;
    }

    public void setMessageId(Long messageId) {
        this.messageId = messageId;
    }

    public Long getSequence() {
        return sequence;
    }

    public void setSequence(Long sequence) {
        this.sequence = sequence;
    }

    public Long getSenderId() {
        return senderId;
    }

    public void setSenderId(Long senderId) {
        this.senderId = senderId;
    }

    public Long getRecipientId() {
        return recipientId;
    }

    public void setRecipientId(Long recipientId) {
        this.recipientId = recipientId;
    }

    public Long getEpoch() {
        return epoch;
    }

    public void setEpoch(Long epoch) {
        this.epoch = epoch;
    }

    public String getClientMsgId() {
        return clientMsgId;
    }

    public void setClientMsgId(String clientMsgId) {
        this.clientMsgId = clientMsgId;
    }

    public String getCiphertext() {
        return ciphertext;
    }

    public void setCiphertext(String ciphertext) {
        this.ciphertext = ciphertext;
    }

    public String getIv() {
        return iv;
    }

    public void setIv(String iv) {
        this.iv = iv;
    }

    public String getMessageType() {
        return messageType;
    }

    public void setMessageType(String messageType) {
        this.messageType = messageType;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Boolean getDuplicate() {
        return duplicate;
    }

    public void setDuplicate(Boolean duplicate) {
        this.duplicate = duplicate;
    }

    public String getError() {
        return error;
    }

    public void setError(String error) {
        this.error = error;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public List<Long> getMemberIds() {
        return memberIds;
    }

    public void setMemberIds(List<Long> memberIds) {
        this.memberIds = memberIds;
    }

    public Long getAffectedUserId() {
        return affectedUserId;
    }

    public void setAffectedUserId(Long affectedUserId) {
        this.affectedUserId = affectedUserId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }
}
