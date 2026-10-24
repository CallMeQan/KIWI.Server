package com.callmeqan.model;

import java.time.Instant;

public record ErrorResponse(
        int status,
        String code,
        String message,
        String path,
        Instant timestamp
) {
}
