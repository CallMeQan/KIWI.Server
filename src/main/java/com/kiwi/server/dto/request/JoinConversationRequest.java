package com.kiwi.server.dto.request;

public final class JoinConversationRequest {
    private final String code;

    public JoinConversationRequest(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
