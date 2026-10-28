package com.kiwi.server.config;

import com.kiwi.server.exception.DataAccessException;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Thin JDBC helper.
 *
 * DAOs call {@link #withConnection(SqlWork)}. Services that must commit several
 * DAO calls together wrap the work in {@link #inTransaction(SqlWork)}. A
 * thread-local connection lets nested DAO calls join the active transaction
 * without changing DAO method signatures.
 *
 * No connection is opened at boot. This keeps the health endpoint available
 * while PostgreSQL is down and makes configuration failures independent of DB
 * availability.
 *
 * Note: Our Professor doesn't allow ORM, only SQL statement
 */
public final class Database {
    private static final Logger logger = LoggerFactory.getLogger(Database.class);

    @FunctionalInterface
    public interface SqlWork<T> {
        T run(Connection connection) throws SQLException;
    }

    private final String url;
    private final String user;
    private final String password;
    private final ThreadLocal<Connection> transactionConnection = new ThreadLocal<>();

    public Database(AppConfig config) {
        this.url = config.getDbUrl();
        this.user = config.getDbUser();
        this.password = config.getDbPassword();
        loadDriver();
    }

    public <T> T withConnection(SqlWork<T> work) {
        Objects.requireNonNull(work, "work");
        Connection bound = transactionConnection.get();
        if (bound != null) {
            try {
                return work.run(bound);
            } catch (SQLException e) {
                throw new DataAccessException("Database operation failed", e);
            }
        }

        try (Connection connection = open()) {
            return work.run(connection);
        } catch (SQLException e) {
            throw new DataAccessException("Database operation failed", e);
        }
    }

    public <T> T inTransaction(SqlWork<T> work) {
        Objects.requireNonNull(work, "work");
        if (transactionConnection.get() != null) {
            return withConnection(work);
        }

        try (Connection connection = open()) {
            boolean previousAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            transactionConnection.set(connection);
            logger.debug("Transaction started");
            try {
                T result = work.run(connection);
                connection.commit();
                logger.debug("Transaction committed");
                return result;
            } catch (SQLException e) {
                rollback(connection, e);
                logger.debug("Transaction rolled back after SQL failure");
                throw new DataAccessException("Transaction failed", e);
            } catch (RuntimeException e) {
                rollback(connection, e);
                logger.debug("Transaction rolled back after application failure");
                throw e;
            } finally {
                transactionConnection.remove();
                restoreAutoCommit(connection, previousAutoCommit);
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not open a database transaction", e);
        }
    }

    private Connection open() throws SQLException {
        logger.debug("Opening database connection");
        return DriverManager.getConnection(url, user, password);
    }

    private static void rollback(Connection connection, Throwable cause) {
        try {
            connection.rollback();
        } catch (SQLException rollbackFailure) {
            cause.addSuppressed(rollbackFailure);
        }
    }

    private static void restoreAutoCommit(Connection connection, boolean autoCommit) {
        try {
            connection.setAutoCommit(autoCommit);
        } catch (SQLException e) {
            logger.warn("Could not restore auto-commit state: {}", e.getMessage());
        }
    }

    private static void loadDriver() {
        try {
            Class.forName("org.postgresql.Driver");
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("PostgreSQL JDBC driver is not on the classpath", e);
        }
    }
}
