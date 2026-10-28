package com.kiwi.server.exception;

/**
 * Delivery-token failure. Unlike a missing bearer token, this must not emit a
 * {@code WWW-Authenticate: Bearer} challenge.
 */
public class InvalidDeliveryTokenException extends ApiException {
    public InvalidDeliveryTokenException() {
        super(401, "INVALID_DELIVERY_TOKEN", "Invalid delivery token");
    }
}
