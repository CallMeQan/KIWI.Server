package com.kiwi.server.model;

/**
 * One-to-one conversation. The pair is stored in ascending user-ID order.
 */
public final class DirectConversation extends Conversation {
    public static final String TYPE = "DIRECT";

    private long directUserLow;
    private long directUserHigh;

    @Override
    public String getType() {
        return TYPE;
    }

    public long getDirectUserLow() {
        return directUserLow;
    }

    public void setDirectUserLow(long directUserLow) {
        this.directUserLow = directUserLow;
    }

    public long getDirectUserHigh() {
        return directUserHigh;
    }

    public void setDirectUserHigh(long directUserHigh) {
        this.directUserHigh = directUserHigh;
    }
}
