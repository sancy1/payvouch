package dev.payvouch.storage.postgres;

import dev.payvouch.core.storage.TenantContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

/** Shared test database helpers: mirrors PostgresSchemaTests.DbInit in the .NET suite. */
final class TestDb {
    static final String TEST_DB = "payvouch_test";

    private TestDb() { }

    /** PAYVOUCH_TEST_DB may hold a full JDBC URL; default matches the .NET suite's local database. */
    static String testJdbcUrl() {
        String env = System.getenv("PAYVOUCH_TEST_DB");
        if (env != null && !env.isBlank()) return env;
        return "jdbc:postgresql://localhost:5433/payvouch_test?user=payvouch&password=local-dev-only";
    }

    private record Base(String base, String query) { }

    private static Base base() {
        String url = testJdbcUrl();
        int q = url.indexOf('?');
        String basePart = q >= 0 ? url.substring(0, q) : url;
        String query = q >= 0 ? url.substring(q) : "";
        return new Base(basePart.substring(0, basePart.lastIndexOf('/')), query);
    }

    static String conn(String db) {
        Base b = base();
        return b.base() + "/" + db + b.query();
    }

    static String migrationsDir() {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null) {
            Path candidate = dir.resolve("database").resolve("migrations");
            if (Files.isDirectory(candidate)) return candidate.toString();
            dir = dir.getParent();
        }
        throw new IllegalStateException("database/migrations not found above " + Paths.get("").toAbsolutePath());
    }

    private static volatile boolean ready;

    /** Shared database: created and migrated once per test run. Tests use unique IDs. */
    static synchronized void init() throws Exception {
        if (ready) return;
        try (Connection admin = DriverManager.getConnection(conn("postgres"))) {
            try (PreparedStatement ps = admin.prepareStatement(
                    "SELECT EXISTS (SELECT 1 FROM pg_database WHERE datname = ?)")) {
                ps.setString(1, TEST_DB);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next() && !rs.getBoolean(1)) {
                        try (Statement create = admin.createStatement()) {
                            create.execute("CREATE DATABASE " + TEST_DB);
                        }
                    }
                }
            }
        }
        new PostgresMigrator(conn(TEST_DB), migrationsDir()).applyPending();
        ready = true;
    }

    static TenantContext seedTenant() throws Exception {
        UUID tenantId = UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(conn(TEST_DB));
             PreparedStatement insert = connection.prepareStatement("INSERT INTO tenant VALUES (?, now())")) {
            insert.setObject(1, tenantId);
            insert.executeUpdate();
        }
        return TenantContext.create(tenantId);
    }

    static void exec(String sql, String db, Object... params) throws SQLException {
        try (Connection connection = DriverManager.getConnection(conn(db));
             PreparedStatement ps = connection.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            ps.executeUpdate();
        }
    }

    static int execUpdate(String sql, String db, Object... params) throws SQLException {
        try (Connection connection = DriverManager.getConnection(conn(db));
             PreparedStatement ps = connection.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            return ps.executeUpdate();
        }
    }

    static long queryLong(String sql, String db, Object... params) throws SQLException {
        try (Connection connection = DriverManager.getConnection(conn(db));
             PreparedStatement ps = connection.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    static String queryString(String sql, String db, Object... params) throws SQLException {
        try (Connection connection = DriverManager.getConnection(conn(db));
             PreparedStatement ps = connection.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }

    static UUID queryUuid(String sql, String db, Object... params) throws SQLException {
        try (Connection connection = DriverManager.getConnection(conn(db));
             PreparedStatement ps = connection.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getObject(1, UUID.class);
            }
        }
    }
}
