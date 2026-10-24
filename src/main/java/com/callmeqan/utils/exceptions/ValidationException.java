package com.callmeqan.utils.exceptions;

public class ValidationException extends ApiException {
    public ValidationException(String message) { super(message); }
    @Override public int httpStatus() { return 400; }
    @Override public String errorCode() { return "VALIDATION_ERROR"; }
}
