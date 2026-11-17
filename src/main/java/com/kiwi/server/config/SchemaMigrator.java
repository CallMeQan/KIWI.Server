package com.kiwi.server.config;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Minimal forward-only SQL migration runner. No ORM, no third-party migration
 * library: plain JDBC plus numbered SQL files.
 *
 * <p>Files live in {@code db/migration} and are named
 * {@code V<number>__<description>.sql}. Each file is applied once, in numeric
 * order, inside its own transaction. Applied versions are recorded in
 * {@code schema_migrations} together with a SHA-256 checksum, so editing a file
 * that has already run is refused instead of silently skipped.
 *
 * <p>Existing databases created by the old hand-applied {@code schema.sql} are
 * adopted automatically: when the bookkeeping table is empty but every table
 * that {@code V1} creates already exists, {@code V1} is recorded as applied
 * without being re-run. This is logged as a warning.
 *
 * <p>Usage:
 * <pre>
 *   .\gradlew.bat migrate              # apply pending migrations
 *   .\gradlew.bat migrate --args=--baseline
 *   java -cp &lt;classpath&gt; com.kiwi.server.config.SchemaMigrator [--baseline] [--dir PATH]
 * </pre>
 */
public final class SchemaMigrator {
    private static final Logger logger = LoggerFactory.getLogger(SchemaMigrator.class);

    public static final Path DEFAULT_MIGRATIONS_DIR = Path.of("db", "migration");
    private static final String MIGRATIONS_TABLE = "schema_migrations";
    private static final Pattern FILE_NAME =
            Pattern.compile("^V(\\d+)__(.+)\\.sql$");
    private static final Pattern CREATE_TABLE =
            Pattern.compile("(?i)CREATE\\s+TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?([a-z_][a-z0-9_]*)");

    private static final String CREATE_MIGRATIONS_TABLE_SQL =
            "CREATE TABLE IF NOT EXISTS " + MIGRATIONS_TABLE + " ("
                    + "version INTEGER PRIMARY KEY,"
                    + "description VARCHAR(200) NOT NULL,"
                    + "checksum CHAR(64) NOT NULL,"
                    + "applied_at TIMESTAMPTZ NOT NULL DEFAULT now()"
                    + ")";

    private static final String INSERT_MIGRATION_SQL =
            "INSERT INTO " + MIGRATIONS_TABLE
                    + " (version, description, checksum) VALUES (?, ?, ?)";

    private final Database database;
    private final Path migrationsDir;

    public SchemaMigrator(Database database) {
        this(database, DEFAULT_MIGRATIONS_DIR);
    }

    public SchemaMigrator(Database database, Path migrationsDir) {
        this.database = database;
        this.migrationsDir = migrationsDir;
    }

    /** Outcome of one {@link #migrate(boolean)} call. */
    public static final class Result {
        private final int applied;
        private final int alreadyApplied;
        private final boolean baselined;
        private final List<Integer> versions;

        public Result(int applied, int alreadyApplied, boolean baselined, List<Integer> versions) {
            this.applied = applied;
            this.alreadyApplied = alreadyApplied;
            this.baselined = baselined;
            this.versions = versions;
        }

        public int getApplied() {
            return applied;
        }

        public int getAlreadyApplied() {
            return alreadyApplied;
        }

        public boolean isBaselined() {
            return baselined;
        }

        public List<Integer> getVersions() {
            return versions;
        }
    }

    private static final class Migration {
        private final int version;
        private final String description;
        private final Path path;
        private final String checksum;
        private final String sql;

        public Migration(int version, String description, Path path, String checksum, String sql) {
            this.version = version;
            this.description = description;
            this.path = path;
            this.checksum = checksum;
            this.sql = sql;
        }

        public int getVersion() {
            return version;
        }

        public String getDescription() {
            return description;
        }

        public Path getPath() {
            return path;
        }

        public String getChecksum() {
            return checksum;
        }

        public String getSql() {
            return sql;
        }
    }

    /**
     * Applies every pending migration.
     *
     * @param forceBaseline when true and no migration has been recorded yet,
     *                      mark the baseline as applied without running it
     * @return counts for logging and tests
     */
    public Result migrate(boolean forceBaseline) {
        List<Migration> migrations = discover();
        ensureMigrationsTable();

        Map<Integer, String> applied = loadApplied();
        boolean baselined = false;

        if (applied.isEmpty()) {
            Migration baseline = migrations.get(0);
            if (forceBaseline || schemaAlreadyPresent(baseline)) {
                recordApplied(baseline);
                applied.put(baseline.getVersion(), baseline.getChecksum());
                baselined = true;
                logger.warn("Adopted existing schema: recorded {} as applied without "
                        + "re-running it. Future changes must use a new migration file.",
                        baseline.getPath().getFileName());
            }
        } else if (forceBaseline) {
            logger.warn("--baseline ignored: {} already contains {} row(s)",
                    MIGRATIONS_TABLE, applied.size());
        }

        List<Integer> appliedNow = new ArrayList<>();
        for (Migration migration : migrations) {
            String recordedChecksum = applied.get(migration.getVersion());
            if (recordedChecksum != null) {
                if (!recordedChecksum.equals(migration.getChecksum())) {
                    throw new IllegalStateException("Checksum mismatch for "
                            + migration.getPath().getFileName() + " (version "
                            + migration.getVersion() + "). The file changed after it was "
                            + "applied; add a new V<n>__*.sql migration instead of "
                            + "editing an applied one.");
                }
                continue;
            }
            logger.info("Applying {} — {}", migration.getPath().getFileName(),
                    migration.getDescription());
            apply(migration);
            appliedNow.add(migration.getVersion());
        }

        int alreadyApplied = migrations.size() - appliedNow.size() - (baselined ? 1 : 0);
        if (appliedNow.isEmpty() && !baselined) {
            logger.info("Database schema is up to date ({} migration(s))",
                    migrations.size());
        }
        return new Result(appliedNow.size(), Math.max(alreadyApplied, 0), baselined,
                List.copyOf(appliedNow));
    }

    /** Reads and validates the migration files without touching the database. */
    public List<Path> discoverFiles() {
        List<Path> paths = new ArrayList<>();
        for (Migration migration : discover()) {
            paths.add(migration.getPath());
        }
        return paths;
    }

    private List<Migration> discover() {
        if (!Files.isDirectory(migrationsDir)) {
            throw new IllegalStateException("Migrations directory not found: "
                    + migrationsDir.toAbsolutePath());
        }
        List<Migration> migrations = new ArrayList<>();
        try (Stream<Path> files = Files.list(migrationsDir)) {
            for (Path file : files.toList()) {
                if (!Files.isRegularFile(file)) {
                    continue;
                }
                String name = file.getFileName().toString();
                Matcher matcher = FILE_NAME.matcher(name);
                if (!matcher.matches()) {
                    if (name.endsWith(".sql")) {
                        throw new IllegalStateException("Invalid migration file name: "
                                + name + " (expected V<number>__<description>.sql)");
                    }
                    continue;
                }
                int version = Integer.parseInt(matcher.group(1));
                String description = matcher.group(2).replace('_', ' ');
                String sql = read(file);
                migrations.add(new Migration(version, description, file,
                        sha256(sql), sql));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not list " + migrationsDir, e);
        }
        migrations.sort((a, b) -> Integer.compare(a.getVersion(), b.getVersion()));
        if (migrations.isEmpty()) {
            throw new IllegalStateException("No migration files found in "
                    + migrationsDir.toAbsolutePath());
        }
        for (int i = 1; i < migrations.size(); i++) {
            if (migrations.get(i - 1).getVersion() == migrations.get(i).getVersion()) {
                throw new IllegalStateException("Duplicate migration version V"
                        + migrations.get(i).getVersion());
            }
        }
        return migrations;
    }

    private void ensureMigrationsTable() {
        database.withConnection(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute(CREATE_MIGRATIONS_TABLE_SQL);
            }
            return null;
        });
    }

    private Map<Integer, String> loadApplied() {
        Map<Integer, String> applied = new HashMap<>();
        database.withConnection(connection -> {
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery(
                         "SELECT version, checksum FROM " + MIGRATIONS_TABLE)) {
                while (rows.next()) {
                    applied.put(rows.getInt("version"),
                            rows.getString("checksum").trim());
                }
            }
            return null;
        });
        return applied;
    }

    private void apply(Migration migration) {
        database.inTransaction(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute(migration.getSql());
            }
            try (PreparedStatement statement =
                         connection.prepareStatement(INSERT_MIGRATION_SQL)) {
                statement.setInt(1, migration.getVersion());
                statement.setString(2, migration.getDescription());
                statement.setString(3, migration.getChecksum());
                statement.executeUpdate();
            }
            return null;
        });
    }

    private void recordApplied(Migration migration) {
        database.withConnection(connection -> {
            try (PreparedStatement statement =
                         connection.prepareStatement(INSERT_MIGRATION_SQL)) {
                statement.setInt(1, migration.getVersion());
                statement.setString(2, migration.getDescription());
                statement.setString(3, migration.getChecksum());
                statement.executeUpdate();
            }
            return null;
        });
    }

    /**
     * True when every table the baseline creates already exists. Used to adopt a
     * database that was initialised by hand from the old {@code schema.sql}.
     */
    private boolean schemaAlreadyPresent(Migration baseline) {
        List<String> tables = new ArrayList<>();
        Matcher matcher = CREATE_TABLE.matcher(baseline.getSql());
        while (matcher.find()) {
            tables.add(matcher.group(1).toLowerCase());
        }
        if (tables.isEmpty()) {
            return false;
        }
        for (String table : tables) {
            if (!tableExists(table)) {
                return false;
            }
        }
        return true;
    }

    private boolean tableExists(String table) {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT 1 FROM information_schema.tables "
                            + "WHERE table_schema = current_schema() AND table_name = ?")) {
                statement.setString(1, table);
                try (ResultSet rows = statement.executeQuery()) {
                    return rows.next();
                }
            }
        });
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read " + file, e);
        }
    }

    private static String sha256(String sql) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(sql.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    public static void main(String[] args) {
        boolean baseline = false;
        Path dir = DEFAULT_MIGRATIONS_DIR;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (arg.equals("--baseline")) {
                baseline = true;
            } else if (arg.equals("--dir")) {
                if (i + 1 >= args.length) {
                    logger.error("--dir needs a path");
                    System.exit(2);
                }
                dir = Path.of(args[++i]);
            } else if (arg.equals("--help") || arg.equals("-h")) {
                System.out.println("Usage: SchemaMigrator [--baseline] [--dir PATH]");
                return;
            } else {
                logger.error("Unknown argument: {}", arg);
                System.exit(2);
            }
        }

        try {
            AppConfig config = AppConfig.fromEnv();
            SchemaMigrator migrator = new SchemaMigrator(new Database(config), dir);
            Result result = migrator.migrate(baseline);
            logger.info("Migrations applied={} alreadyApplied={} baselined={}",
                    result.getApplied(), result.getAlreadyApplied(), result.isBaselined());
        } catch (RuntimeException e) {
            logger.error("Migration failed: {}", e.getMessage());
            System.exit(1);
        }
    }
}
