package com.callmeqan.utils.exceptions;

public class UnauthorizedException extends ApiException {
    public UnauthorizedException(String message) { super(message); }
    @Override public int httpStatus() { return 401; }
    @Override public String errorCode() { return "UNAUTHORIZED"; }
}
