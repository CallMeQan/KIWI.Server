package com.kiwi.server.config;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class SchemaInitializerTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";

    @Test
    void schemaAppliesTwiceToAnEmptySchema() {
        Database database = databaseFromEnv();
        SchemaInitializer initializer = new SchemaInitializer(database);
        String sql = initializer.schemaSql();

        database.withConnection(connection -> {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET LOCAL search_path TO pg_temp");
                statement.execute(sql);
                statement.execute(sql);
                assertEquals(10, countTables(connection));
            } finally {
                connection.rollback();
                connection.setAutoCommit(autoCommit);
            }
            return null;
        });
    }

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

    private static int countTables(java.sql.Connection connection) throws java.sql.SQLException {
        try (Statement statement = connection.createStatement();
             var rows = statement.executeQuery(
                     "SELECT count(*) FROM pg_class "
                             + "WHERE relnamespace = pg_my_temp_schema() "
                             + "AND relkind = 'r'")) {
            rows.next();
            return rows.getInt(1);
        }
    }
}