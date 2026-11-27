package com.kiwi.server.model;

import com.kiwi.server.exception.ValidationException;

public enum MessageType {

    TEXT(false),

    FILE_KEY(false),

    SENDER_KEY(true);

    private final boolean addressedToOneRecipient;

    MessageType(boolean addressedToOneRecipient) {
        this.addressedToOneRecipient = addressedToOneRecipient;
    }

    public boolean isAddressedToOneRecipient() {
        return addressedToOneRecipient;
    }

    public static MessageType fromWire(String text) {
        if (text != null) {
            for (MessageType type : values()) {
                if (type.name().equals(text)) {
                    return type;
                }
            }
        }
        throw new ValidationException("Invalid messageType");
    }
}
