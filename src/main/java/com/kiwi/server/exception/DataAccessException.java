package com.kiwi.server.exception;

/**
 * Unexpected persistence failure. The API layer converts it to a generic 500
 * response; the original SQL exception stays in the server log only.
 */
public class DataAccessException extends RuntimeException {
    public DataAccessException(String message, Throwable cause) {
        super(message, cause);
    }
}
