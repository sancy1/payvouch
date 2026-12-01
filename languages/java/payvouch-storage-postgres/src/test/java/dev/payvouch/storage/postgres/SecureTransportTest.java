package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.security.ClockHealth;
import dev.payvouch.core.security.MessageSigner;
import dev.payvouch.core.security.SignedMessage;
import dev.payvouch.core.storage.TenantContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P2.8-S2-U/I/S: secure transport, message signing and trusted time. */
class SecureTransportTest {

    private static final byte[] KEY = new byte[32];
    private static volatile boolean dbReady;

    /** PAYVOUCH_TEST_DB may hold a full JDBC URL; default matches the .NET suite's local database. */
    private static String testJdbcUrl() {
        String env = System.getenv("PAYVOUCH_TEST_DB");
        if (env != null && !env.isBlank()) return env;
        return "jdbc:postgresql://localhost:5433/payvouch_test?user=payvouch&password=local-dev-only";
    }

    private static String testDbName() {
        String url = testJdbcUrl();
        int q = url.indexOf('?');
        String base = q >= 0 ? url.substring(0, q) : url;
        return base.substring(base.lastIndexOf('/') + 1);
    }

    private static String adminJdbcUrl() {
        String url = testJdbcUrl();
        int q = url.indexOf('?');
        String base = q >= 0 ? url.substring(0, q) : url;
        String query = q >= 0 ? url.substring(q) : "";
        int slash = base.lastIndexOf('/');
        return base.substring(0, slash + 1) + "postgres" + query;
    }

    private static String migrationsDir() {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null) {
            Path candidate = dir.resolve("database").resolve("migrations");
            if (Files.isDirectory(candidate)) return candidate.toString();
            dir = dir.getParent();
        }
        throw new IllegalStateException("database/migrations not found above " + Paths.get("").toAbsolutePath());
    }

    /** Shared database: created and migrated once per test run. Tests use unique IDs. */
    @BeforeAll
    static synchronized void initDb() throws Exception {
        if (dbReady) return;
        try (Connection admin = DriverManager.getConnection(adminJdbcUrl())) {
            try (PreparedStatement ps = admin.prepareStatement(
                    "SELECT EXISTS (SELECT 1 FROM pg_database WHERE datname = ?)")) {
                ps.setString(1, testDbName());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next() && !rs.getBoolean(1)) {
                        try (Statement create = admin.createStatement()) {
                            create.execute("CREATE DATABASE " + testDbName());
                        }
                    }
                }
            }
        }
        new PostgresMigrator(testJdbcUrl(), migrationsDir()).applyPending();
        dbReady = true;
    }

    private static TenantContext seedTenant() throws Exception {
        UUID tenantId = UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(testJdbcUrl());
             PreparedStatement insert = connection.prepareStatement("INSERT INTO tenant VALUES (?, now())")) {
            insert.setObject(1, tenantId);
            insert.executeUpdate();
        }
        return TenantContext.create(tenantId);
    }

    @Test
    void canonicalFormIsDeterministic() {
        String c1 = MessageSigner.canonical("n1", 1000, "{\"b\":2,\"a\":1}");
        String c2 = MessageSigner.canonical("n1", 1000, "{\"a\":1,\"b\":2}");
        assertEquals(c1, c2); // key order does not matter
    }

    @Test
    void signAndVerifyRoundtrip() {
        SignedMessage msg = MessageSigner.create("{\"amount\":100}", KEY);
        assertTrue(MessageSigner.verify(msg, KEY));
    }

    @Test
    void alterationIsRejected() {
        SignedMessage msg = MessageSigner.create("{\"amount\":100}", KEY);
        SignedMessage tampered = new SignedMessage(msg.nonce(), msg.timestampUnixMs(), "{\"amount\":999}", msg.signature());
        assertFalse(MessageSigner.verify(tampered, KEY));
    }

    @Test
    void replayIsRejected() throws Exception {
        TenantContext tenant = seedTenant();
        NonceStore store = new NonceStore(testJdbcUrl());
        SignedMessage msg = MessageSigner.create("{\"amount\":100}", KEY);
        assertTrue(store.verify(tenant, msg, KEY, Duration.ofMinutes(5)).join());
        assertFalse(store.verify(tenant, msg, KEY, Duration.ofMinutes(5)).join()); // replay
    }

    @Test
    void skewIsRejected() throws Exception {
        TenantContext tenant = seedTenant();
        NonceStore store = new NonceStore(testJdbcUrl());
        long old = Instant.now().toEpochMilli() - Duration.ofMinutes(5).toMillis();
        SignedMessage msg = MessageSigner.create("{\"amount\":100}", KEY, null, old);
        assertFalse(store.verify(tenant, msg, KEY, Duration.ofMinutes(10), 30_000).join());
    }

    @Test
    void clockHealthDetectsDrift() {
        long now = Instant.now().toEpochMilli();
        assertTrue(ClockHealth.isHealthy(now, now + 1000));
        assertFalse(ClockHealth.isHealthy(now, now + 60_000));
    }
}
