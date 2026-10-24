package com.kiwi.server.exception;

public class ValidationException extends ApiException {
    public ValidationException(String message) {
        super(400, "VALIDATION_ERROR", message);
    }

    public ValidationException(String message, Throwable cause) {
        super(400, "VALIDATION_ERROR", message, cause);
    }
}
