package com.kiwi.server.exception;

public class InvalidDeliveryTokenException extends ApiException {
    public InvalidDeliveryTokenException() {
        super(401, "INVALID_DELIVERY_TOKEN", "Invalid delivery token");
    }
}
