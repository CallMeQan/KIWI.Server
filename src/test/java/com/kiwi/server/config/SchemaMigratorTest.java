package com.kiwi.server.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Exercises the migration tool against a real PostgreSQL database.
 *
 * <p>On a database initialised by hand from the old {@code schema.sql} the
 * baseline is adopted; on an empty database {@code V1} is applied for real.
 * Either way a second run must be a no-op.
 */
class SchemaMigratorTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";
    private static final Path MIGRATIONS = Path.of("db", "migration");

    private static Database databaseFromEnv() {
        String url = System.getenv("KIWI_TEST_DB_URL");
        String user = System.getenv("KIWI_TEST_DB_USER");
        String password = System.getenv("KIWI_TEST_DB_PASSWORD");
        assumeTrue(url != null && !url.isBlank()
                        && user != null && !user.isBlank()
                        && password != null && !password.isBlank(),
                "KIWI_TEST_DB_URL, KIWI_TEST_DB_USER, and "
                        + "KIWI_TEST_DB_PASSWORD are not set");
        return new Database(AppConfig.of(0, url, user, password, JWT_SECRET,
                Path.of("."), 1440));
    }

    @Test
    void migrateIsIdempotentAndRecordsTheBaseline() {
        Database database = databaseFromEnv();
        SchemaMigrator migrator = new SchemaMigrator(database, MIGRATIONS);

        migrator.migrate(false);
        SchemaMigrator.Result second = migrator.migrate(false);

        assertEquals(0, second.getApplied(), "a second run must apply nothing");
        assertTrue(second.getAlreadyApplied() >= 2, "all applied versions must be recorded");
        assertEquals(1, countVersion(database, 1),
                "V1 must be recorded exactly once");
    }

    @Test
    void baselineSqlAppliesToAnEmptySchema() {
        Database database = databaseFromEnv();
        String baselineSql = readBaseline();

        database.withConnection(connection -> {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("SET LOCAL search_path TO pg_temp");
                }
                try (Statement statement = connection.createStatement()) {
                    statement.execute(baselineSql);
                }
                assertEquals(10, countTempTables(connection),
                        "the baseline must create ten application tables");
            } finally {
                connection.rollback();
                connection.setAutoCommit(autoCommit);
            }
            return null;
        });
    }

    @Test
    void rejectsAMissingMigrationsDirectory(@TempDir Path tempDir) {        Database database = new Database(AppConfig.of(0,
                "jdbc:postgresql://localhost:5432/kiwi_missing_dir_test",
                "unused", "unused", JWT_SECRET, Path.of("."), 1440));
        SchemaMigrator migrator = new SchemaMigrator(database,
                tempDir.resolve("does-not-exist"));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> migrator.migrate(false));
        assertTrue(error.getMessage().contains("Migrations directory not found"));
    }

    private static int countVersion(Database database, int version) {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT count(*) FROM schema_migrations WHERE version = ?")) {
                statement.setInt(1, version);
                try (ResultSet rows = statement.executeQuery()) {
                    rows.next();
                    return rows.getInt(1);
                }
            }
        });
    }

    private static String readBaseline() {
        try {
            return Files.readString(MIGRATIONS.resolve("V1__initial_schema.sql"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static int countTempTables(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(
                     "SELECT count(*) FROM pg_class "
                             + "WHERE relnamespace = pg_my_temp_schema() "
                             + "AND relkind = 'r'")) {
            rows.next();
            return rows.getInt(1);
        }
    }
}
