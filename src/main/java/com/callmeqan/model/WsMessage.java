package com.callmeqan.model;

import java.time.Instant;

public record WsMessage(String type, String message, Instant timestamp) {
}
