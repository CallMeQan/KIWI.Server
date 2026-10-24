package com.callmeqan.utils.exceptions;

public class NotFoundException extends ApiException {
    public NotFoundException(String message) { super(message); }
    @Override public int httpStatus() { return 404; }
    @Override public String errorCode() { return "NOT_FOUND"; }
}