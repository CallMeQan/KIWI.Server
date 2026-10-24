package com.callmeqan.model;

import java.time.Instant;

public record HelloResponse(String message, Instant timestamp) {
}
