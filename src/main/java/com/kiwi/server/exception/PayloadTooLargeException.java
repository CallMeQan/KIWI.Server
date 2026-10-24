package com.kiwi.server.exception;

public class PayloadTooLargeException extends ApiException {
    public PayloadTooLargeException(String message) {
        super(413, "PAYLOAD_TOO_LARGE", message);
    }
}
