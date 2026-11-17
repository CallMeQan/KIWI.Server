package com.kiwi.server.service.auth;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;
import com.kiwi.server.dto.response.UserResponse;
import com.kiwi.server.model.User;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthSerializationTest {
    private final Gson gson = new GsonBuilder()
            .serializeNulls()
            .registerTypeAdapter(Instant.class,
                    (JsonSerializer<Instant>) (value, type, context) ->
                            new JsonPrimitive(value.toString()))
            .create();

    @Test
    void userEntityNeverSerializesPasswordHash() {
        User user = new User("alice", "$2a$12$secret-hash-value");
        user.setId(1L);
        user.setCreatedAt(Instant.parse("2026-10-26T00:00:00Z"));

        String json = gson.toJson(user);

        assertFalse(json.contains("passwordHash"));
        assertFalse(json.contains("password_hash"));
        assertFalse(json.contains("$2a$"));
        assertTrue(json.contains("\"username\":\"alice\""));
    }

    @Test
    void userResponseHasOnlyPublicFields() {
        UserResponse response = new UserResponse(1L, "alice", null,
                Instant.parse("2026-10-26T00:00:00Z"));

        String json = gson.toJson(response);

        assertFalse(json.contains("password"));
        assertFalse(json.contains("$2a$"));
        assertTrue(json.contains("\"userId\":1"));
        assertTrue(json.contains("\"username\":\"alice\""));
    }
}
