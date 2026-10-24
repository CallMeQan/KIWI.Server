package com.kiwi.server.exception;

public class MethodNotAllowedException extends ApiException {
    private final String allowedMethod;

    public MethodNotAllowedException(String allowedMethod) {
        super(405, "METHOD_NOT_ALLOWED", "Method not allowed; use " + allowedMethod);
        this.allowedMethod = allowedMethod;
    }

    public String getAllowedMethod() {
        return allowedMethod;
    }
}
