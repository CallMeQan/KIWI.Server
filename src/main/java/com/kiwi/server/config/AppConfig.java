package com.kiwi.server.config;

import io.github.cdimascio.dotenv.Dotenv;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class AppConfig {
    private static final Logger logger = LoggerFactory.getLogger(AppConfig.class);
    public static final int DEFAULT_PORT = 8080;
    public static final String DEFAULT_DB_URL = "jdbc:postgresql://localhost:5432/mydb";
    public static final String DEFAULT_DB_USER = "postgres";
    public static final Path DEFAULT_UPLOAD_DIR = Path.of("./uploads");
    public static final long DEFAULT_TOKEN_TTL_MIN = 1440L;
    public static final long DEFAULT_INVITE_TTL_MIN = 1440L;
    public static final int MIN_JWT_SECRET_BYTES = 32;

    /**
     * Hard cap for an uploaded file ciphertext. Must match
     * {@code ck_file_size_max} in {@code schema.sql} (25 MiB).
     */
    public static final long MAX_FILE_BYTES = 26_214_400L;

    /**
     * Lifetime of a single-use file-upload delivery token.
     */
    public static final long DELIVERY_TOKEN_TTL_MIN = 10L;

    private final int port;
    private final String dbUrl;
    private final String dbUser;
    private final String dbPassword;
    private final String jwtSecret;
    private final Path uploadDir;
    private final long tokenTtlMinutes;
    private final long inviteTtlMinutes;

    private AppConfig(int port, String dbUrl, String dbUser, String dbPassword,
                      String jwtSecret, Path uploadDir, long tokenTtlMinutes,
                      long inviteTtlMinutes) {
        this.port = port;
        this.dbUrl = dbUrl;
        this.dbUser = dbUser;
        this.dbPassword = dbPassword;
        this.jwtSecret = jwtSecret;
        this.uploadDir = uploadDir;
        this.tokenTtlMinutes = tokenTtlMinutes;
        this.inviteTtlMinutes = inviteTtlMinutes;
        validate();
        logger.debug("Configuration loaded: port={}, uploadDir={}, tokenTtlMinutes={}, "
                        + "inviteTtlMinutes={}",
                port, uploadDir, tokenTtlMinutes, inviteTtlMinutes);
    }

    /**
     * Loads configuration from the local .env file.
     */
    public static AppConfig fromEnv() {
        Dotenv env = Dotenv.load();
        return fromLookup(env::get);
    }

    /**
     * Builds configuration from explicit values. This keeps tests independent
     * of whatever happens to be in the developer's .env file.
     */
    public static AppConfig from(Map<String, String> values) {
        Objects.requireNonNull(values, "values");
        return fromLookup(values::get);
    }

    private static AppConfig fromLookup(Function<String, String> lookup) {
        List<String> errors = new ArrayList<>();

        int port = parseInt(lookup.apply("KIWI_PORT"), DEFAULT_PORT, "KIWI_PORT", errors);
        String dbUrl = valueOrDefault(lookup.apply("KIWI_DB_URL"), DEFAULT_DB_URL);
        String dbUser = valueOrDefault(lookup.apply("KIWI_DB_USER"), DEFAULT_DB_USER);
        String dbPassword = required(lookup, "KIWI_DB_PASSWORD", errors);
        String jwtSecret = required(lookup, "KIWI_JWT_SECRET", errors);
        long tokenTtl = parseLong(lookup.apply("KIWI_TOKEN_TTL_MIN"),
                DEFAULT_TOKEN_TTL_MIN, "KIWI_TOKEN_TTL_MIN", errors);
        long inviteTtl = parseLong(lookup.apply("KIWI_INVITE_TTL_MIN"),
                DEFAULT_INVITE_TTL_MIN, "KIWI_INVITE_TTL_MIN", errors);
        Path uploadDir = Path.of(valueOrDefault(lookup.apply("KIWI_UPLOAD_DIR"),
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

        return new AppConfig(port, dbUrl, dbUser, dbPassword, jwtSecret, uploadDir,
                tokenTtl, inviteTtl);
    }

    public static AppConfig of(int port, String dbUrl, String dbUser, String dbPassword,
                               String jwtSecret, Path uploadDir, long tokenTtlMinutes) {
        return new AppConfig(port, dbUrl, dbUser, dbPassword, jwtSecret, uploadDir,
                tokenTtlMinutes, DEFAULT_INVITE_TTL_MIN);
    }

    public static AppConfig of(int port, String dbUrl, String dbUser, String dbPassword,
                               String jwtSecret, Path uploadDir, long tokenTtlMinutes,
                               long inviteTtlMinutes) {
        return new AppConfig(port, dbUrl, dbUser, dbPassword, jwtSecret, uploadDir,
                tokenTtlMinutes, inviteTtlMinutes);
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
        if (inviteTtlMinutes <= 0) {
            throw new IllegalArgumentException("Invite TTL must be positive");
        }
    }

    private static String required(Function<String, String> lookup, String name,
                                   List<String> errors) {
        String value = lookup.apply(name);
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

    public long getInviteTtlMinutes() {
        return inviteTtlMinutes;
    }
}
