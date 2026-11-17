package com.kiwi.server.model;

import com.kiwi.server.exception.ValidationException;

/**
 * The kind of an opaque message. The server never reads the content; it only needs the kind
 * to route the message and to apply the recipient rule. On the wire (JSON, database column
 * msg_type) the kind is the text of {@link #name()}.
 */
public enum MessageType {
    /** Ordinary encrypted text. */
    TEXT(false),
    /** An encrypted file id and file key. */
    FILE_KEY(false),
    /** A sender key sealed for exactly one group member. */
    SENDER_KEY(true);

    private final boolean addressedToOneRecipient;

    MessageType(boolean addressedToOneRecipient) {
        this.addressedToOneRecipient = addressedToOneRecipient;
    }

    /** True when the message goes to one named member only and must carry a recipientId. */
    public boolean isAddressedToOneRecipient() {
        return addressedToOneRecipient;
    }

    /**
     * Reads the text a client sent.
     *
     * @throws ValidationException if it is missing or not one of the three kinds
     */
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
