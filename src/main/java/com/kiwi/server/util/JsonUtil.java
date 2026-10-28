package com.kiwi.server.util;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;

import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Shared Gson instance.
 *
 * Nulls are serialized so every response contains "message" and "data" keys,
 * as required by the API envelope. Instants are ISO-8601 UTC strings.
 */
public final class JsonUtil {
    private static final Logger logger = LoggerFactory.getLogger(JsonUtil.class);

    public static final Gson GSON = new GsonBuilder()
            .serializeNulls()
            .registerTypeAdapter(Instant.class,
                    (JsonSerializer<Instant>) (value, type, context) ->
                            new JsonPrimitive(value.toString()))
            .registerTypeAdapter(Instant.class,
                    (JsonDeserializer<Instant>) (json, type, context) ->
                            Instant.parse(json.getAsString()))
            .create();

    /**
     * Omits null fields. Used by the WebSocket envelope, where absent fields
     * mean "not applicable".
     */
    public static final Gson GSON_COMPACT = new GsonBuilder()
            .registerTypeAdapter(Instant.class,
                    (JsonSerializer<Instant>) (value, type, context) ->
                            new JsonPrimitive(value.toString()))
            .registerTypeAdapter(Instant.class,
                    (JsonDeserializer<Instant>) (json, type, context) ->
                            Instant.parse(json.getAsString()))
            .create();

    static {
        logger.debug("JSON serializer configured");
    }

    private JsonUtil() {
    }
}
