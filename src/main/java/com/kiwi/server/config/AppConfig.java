package com.kiwi.server.config;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class AppConfig {
    public static final int DEFAULT_PORT = 8080;
    public static final String DEFAULT_DB_URL = "jdbc:oracle:thin:@localhost:1521/XEPDB1";
    public static final String DEFAULT_DB_USER = "kiwi";
    public static final Path DEFAULT_UPLOAD_DIR = Path.of("./uploads");
    public static final long DEFAULT_TOKEN_TTL_MIN = 1440L;
    public static final int MIN_JWT_SECRET_BYTES = 32;

    private final int port;
    private final String dbUrl;
    private final String dbUser;
    private final String dbPassword;
    private final String jwtSecret;
    private final Path uploadDir;
    private final long tokenTtlMinutes;

    private AppConfig(int port, String dbUrl, String dbUser, String dbPassword,
                      String jwtSecret, Path uploadDir, long tokenTtlMinutes) {
        this.port = port;
        this.dbUrl = dbUrl;
        this.dbUser = dbUser;
        this.dbPassword = dbPassword;
        this.jwtSecret = jwtSecret;
        this.uploadDir = uploadDir;
        this.tokenTtlMinutes = tokenTtlMinutes;
        validate();
    }

    public static AppConfig fromEnv() {
        return fromEnv(System.getenv());
    }

    /**
     * Separated from {@link System#getenv()} so the mapping can be tested.
     */
    public static AppConfig fromEnv(Map<String, String> env) {
        List<String> errors = new ArrayList<>();

        int port = parseInt(env.get("KIWI_PORT"), DEFAULT_PORT, "KIWI_PORT", errors);
        String dbUrl = valueOrDefault(env.get("KIWI_DB_URL"), DEFAULT_DB_URL);
        String dbUser = valueOrDefault(env.get("KIWI_DB_USER"), DEFAULT_DB_USER);
        String dbPassword = required(env, "KIWI_DB_PASSWORD", errors);
        String jwtSecret = required(env, "KIWI_JWT_SECRET", errors);
        long tokenTtl = parseLong(env.get("KIWI_TOKEN_TTL_MIN"),
                DEFAULT_TOKEN_TTL_MIN, "KIWI_TOKEN_TTL_MIN", errors);
        Path uploadDir = Path.of(valueOrDefault(env.get("KIWI_UPLOAD_DIR"),
                DEFAULT_UPLOAD_DIR.toString()));

        if (jwtSecret != null
                && jwtSecret.getBytes(StandardCharsets.UTF_8).length < MIN_JWT_SECRET_BYTES) {
            errors.add("KIWI_JWT_SECRET must be at least " + MIN_JWT_SECRET_BYTES
                    + " UTF-8 bytes");
        }

        if (!errors.isEmpty()) {
            throw new IllegalStateException("Invalid KIWI configuration:\n - "
                    + String.join("\n - ", errors));
        }

        return new AppConfig(port, dbUrl, dbUser, dbPassword, jwtSecret, uploadDir, tokenTtl);
    }

    public static AppConfig of(int port, String dbUrl, String dbUser, String dbPassword,
                               String jwtSecret, Path uploadDir, long tokenTtlMinutes) {
        return new AppConfig(port, dbUrl, dbUser, dbPassword, jwtSecret, uploadDir,
                tokenTtlMinutes);
    }

    private void validate() {
        if (port < 0 || port > 65_535) {
            throw new IllegalArgumentException("Port must be between 0 and 65535: " + port);
        }
        if (dbUrl == null || dbUrl.isBlank()) {
            throw new IllegalArgumentException("Database URL is required");
        }
        if (dbUser == null || dbUser.isBlank()) {
            throw new IllegalArgumentException("Database user is required");
        }
        if (dbPassword == null || dbPassword.isBlank()) {
            throw new IllegalArgumentException("Database password is required");
        }
        if (jwtSecret == null
                || jwtSecret.getBytes(StandardCharsets.UTF_8).length < MIN_JWT_SECRET_BYTES) {
            throw new IllegalArgumentException("JWT secret must be at least "
                    + MIN_JWT_SECRET_BYTES + " UTF-8 bytes");
        }
        if (uploadDir == null) {
            throw new IllegalArgumentException("Upload directory is required");
        }
        if (tokenTtlMinutes <= 0) {
            throw new IllegalArgumentException("Token TTL must be positive");
        }
    }

    private static String required(Map<String, String> env, String name, List<String> errors) {
        String value = env.get(name);
        if (value == null || value.isBlank()) {
            errors.add(name + " is required");
            return null;
        }
        return value;
    }

    private static String valueOrDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static int parseInt(String value, int fallback, String name, List<String> errors) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            errors.add(name + " must be an integer: " + value);
            return fallback;
        }
    }

    private static long parseLong(String value, long fallback, String name, List<String> errors) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            errors.add(name + " must be an integer: " + value);
            return fallback;
        }
    }

    public int getPort() {
        return port;
    }

    public String getDbUrl() {
        return dbUrl;
    }

    public String getDbUser() {
        return dbUser;
    }

    public String getDbPassword() {
        return dbPassword;
    }

    public String getJwtSecret() {
        return jwtSecret;
    }

    public Path getUploadDir() {
        return uploadDir;
    }

    public long getTokenTtlMinutes() {
        return tokenTtlMinutes;
    }
}
