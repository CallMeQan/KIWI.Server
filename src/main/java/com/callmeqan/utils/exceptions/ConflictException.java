package com.callmeqan.utils.exceptions;

public class ConflictException extends ApiException {
    public ConflictException(String message) { super(message); }
    @Override public int httpStatus() { return 409; }
    @Override public String errorCode() { return "CONFLICT"; }
}
