package com.callmeqan.utils.exceptions;

public abstract class ApiException extends RuntimeException {
    protected ApiException(String message) {
        super(message);
    }
    public abstract int httpStatus();
    public abstract String errorCode();
}