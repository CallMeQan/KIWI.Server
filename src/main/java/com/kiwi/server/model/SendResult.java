package com.kiwi.server.model;

public final class SendResult {
    private final Message message;
    private final boolean duplicate;

    public SendResult(Message message, boolean duplicate) {
        this.message = message;
        this.duplicate = duplicate;
    }

    public Message getMessage() {
        return message;
    }

    public boolean isDuplicate() {
        return duplicate;
    }
}
