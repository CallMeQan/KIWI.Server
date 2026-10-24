package com.kiwi.server.exception;

/**
 * Base class for expected API failures. The HTTP status is part of the
 * contract; the internal error code is for logs and tests and is not serialized
 * in the response envelope.
 */
public abstract class ApiException extends RuntimeException {
    private final int httpStatus;
    private final String errorCode;

    protected ApiException(int httpStatus, String errorCode, String message) {
        super(message);
        this.httpStatus = httpStatus;
        this.errorCode = errorCode;
    }

    protected ApiException(int httpStatus, String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.httpStatus = httpStatus;
        this.errorCode = errorCode;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
