package com.kiwi.server.config;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Statement;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class SchemaInitializer {
    private static final Logger logger = LoggerFactory.getLogger(SchemaInitializer.class);
    private static final String SCHEMA_RESOURCE = "schema.sql";

    private final Database database;

    public SchemaInitializer(Database database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    public void initialize() {
        String sql = schemaSql();
        database.inTransaction(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
            }
            return null;
        });
        logger.info("Database schema initialized");
    }

    String schemaSql() {
        ClassLoader loader = SchemaInitializer.class.getClassLoader();
        try (InputStream stream = loader.getResourceAsStream(SCHEMA_RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException("Missing schema resource: "
                        + SCHEMA_RESOURCE);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read schema resource", e);
        }
    }

    public static void main(String[] args) {
        AppConfig config = AppConfig.fromEnv();
        new SchemaInitializer(new Database(config)).initialize();
    }
}