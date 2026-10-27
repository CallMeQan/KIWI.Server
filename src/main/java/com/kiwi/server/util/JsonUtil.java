package com.kiwi.server.util;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;

import java.time.Instant;
import java.util.logging.Logger;

/**
 * Shared Gson instance.
 *
 * Nulls are serialized so every response contains "message" and "data" keys,
 * as required by the API envelope. Instants are ISO-8601 UTC strings.
 */
public final class JsonUtil {
    private static final Logger logger = Logger.getLogger(JsonUtil.class.getName());

    public static final Gson GSON = new GsonBuilder()
            .serializeNulls()
            .registerTypeAdapter(Instant.class,
                    (JsonSerializer<Instant>) (value, type, context) ->
                            new JsonPrimitive(value.toString()))
            .registerTypeAdapter(Instant.class,
                    (JsonDeserializer<Instant>) (json, type, context) ->
                            Instant.parse(json.getAsString()))
            .create();

    static {
        logger.fine("JSON serializer configured");
    }

    private JsonUtil() {
    }
}
