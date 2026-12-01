package com.kiwi.server.config;

import com.kiwi.server.exception.DataAccessException;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
        Connection bound = transactionConnection.get();
        try {
            if (bound != null){
                return work.run(bound);
            }
            Connection conn = open();
            return work.run(conn);
        } catch (SQLException e) {
            throw new DataAccessException("Database operation failed", e);
        }
    }

    public <T> T inTransaction(SqlWork<T> work) {
        if (transactionConnection.get() != null) {
            return withConnection(work);
        }

        try {
            Connection conn = open();

            // Warning possible bug... >w<
            // JDBC told that changing this mode during a transaction will commit it.
            // So I decide to remove the restoreAutoCommit method.
            conn.setAutoCommit(false);
            transactionConnection.set(conn);
            try {
                T result = work.run(conn);
                conn.commit();
                return result;
            } catch (SQLException e) {
                rollback(conn, e);
                throw new DataAccessException("Transaction failed", e);
            } catch (RuntimeException e) {
                rollback(conn, e);
                throw e;
            } finally {
                transactionConnection.remove();
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not open a database transaction", e);
        }
    }

    private Connection open() throws SQLException {
        return DriverManager.getConnection(url, user, password);
    }

    private static void rollback(Connection connection, Throwable cause) {
        try {
            connection.rollback();
        } catch (SQLException rollbackFailure) {
            cause.addSuppressed(rollbackFailure);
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
