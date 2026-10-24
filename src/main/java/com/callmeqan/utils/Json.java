package com.callmeqan.utils;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;

import java.time.Instant;

public final class Json {
    public static final Gson GSON = new GsonBuilder().registerTypeAdapter(
            Instant.class,
            (JsonSerializer<Instant>) (src, type, ctx) -> new JsonPrimitive(src.toString())
    ).create();

    private Json() {
    }
}