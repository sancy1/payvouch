package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.storage.TenantContext;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P1.2-S2-U: mapping and validation tests (no database). */
class TenantContextTest {

    @Test
    void createRejectsEmptyGuid() {
        assertThrows(IllegalArgumentException.class, () -> TenantContext.create(new UUID(0, 0)));
        UUID id = UUID.randomUUID();
        assertEquals(id, TenantContext.create(id).tenantId());
    }

    @Test
    void migratorAcceptsAMigrationsDirectory() throws IOException {
        Path dir = Files.createTempDirectory("pv-mig-");
        try {
            Files.writeString(dir.resolve("0001_first.sql"), "SELECT 1;");
            PostgresMigrator migrator = new PostgresMigrator("jdbc:postgresql://unused", dir.toString());
            assertNotNull(migrator);
        } finally {
            Files.deleteIfExists(dir.resolve("0001_first.sql"));
            Files.deleteIfExists(dir);
        }
    }
}

/** T-P1.2-S2-I/S: real PostgreSQL constraint and permission tests. */
class PostgresSchemaTest {

    private static final String MIGRATE_DB = "payvouch_migrate_test";

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private record Seed(UUID tenantA, UUID tenantB, UUID intentId, UUID operationId, String publicRef) { }

    private static Seed seed() throws Exception {
        Seed seed = new Seed(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "pv-" + UUID.randomUUID().toString().replace("-", ""));
        TestDb.exec("INSERT INTO tenant VALUES (?), (?)", TestDb.TEST_DB, seed.tenantA(), seed.tenantB());
        TestDb.exec(
                "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) "
                        + "VALUES (?, ?, 1, 100, 'NGN', '{}', decode(repeat('00',32),'hex'), 1)",
                TestDb.TEST_DB, seed.tenantA(), seed.intentId());
        TestDb.exec(
                "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) "
                        + "VALUES (?, ?, ?, ?, 1, 'CREATED')",
                TestDb.TEST_DB, seed.tenantA(), seed.operationId(), seed.publicRef(), seed.intentId());
        return seed;
    }

    @Test
    void migrateEmptyDatabaseThenRerunIsANoop() throws Exception {
        try (Connection admin = DriverManager.getConnection(TestDb.conn("postgres"))) {
            try (Statement st = admin.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS " + MIGRATE_DB + " WITH (FORCE)");
                st.execute("CREATE DATABASE " + MIGRATE_DB);
            }
        }

        List<String> first = new PostgresMigrator(TestDb.conn(MIGRATE_DB), TestDb.migrationsDir()).applyPending();
        assertTrue(first.stream().anyMatch(v -> v.startsWith("0001_initial")));
        List<String> second = new PostgresMigrator(TestDb.conn(MIGRATE_DB), TestDb.migrationsDir()).applyPending();
        assertTrue(second.isEmpty());
    }

    @Test
    void duplicateTenantKeyRejectedByDatabase() throws Exception {
        Seed seed = seed();
        String key = "k-" + UUID.randomUUID().toString().replace("-", "");
        TestDb.exec(
                "INSERT INTO idempotency_key(tenant_id,idem_key,fingerprint,operation_id) VALUES (?, ?, decode(?, 'hex'), ?)",
                TestDb.TEST_DB, seed.tenantA(), key, "01", seed.operationId());
        SQLException ex = assertThrows(SQLException.class, () -> TestDb.exec(
                "INSERT INTO idempotency_key(tenant_id,idem_key,fingerprint,operation_id) VALUES (?, ?, decode(?, 'hex'), ?)",
                TestDb.TEST_DB, seed.tenantA(), key, "02", seed.operationId()));
        assertEquals("23505", ex.getSQLState()); // unique_violation
    }

    @Test
    void crossTenantReferenceRejectedByForeignKey() throws Exception {
        Seed seed = seed();
        SQLException ex = assertThrows(SQLException.class, () -> TestDb.exec(
                "INSERT INTO idempotency_key(tenant_id,idem_key,fingerprint,operation_id) VALUES (?, ?, decode(?, 'hex'), ?)",
                TestDb.TEST_DB, seed.tenantB(), "k-" + UUID.randomUUID().toString().replace("-", ""), "01", seed.operationId()));
        assertEquals("23503", ex.getSQLState()); // foreign_key_violation
    }

    @Test
    void runtimeRoleCannotRewriteHistory() throws Exception {
        Seed seed = seed();
        TestDb.exec(
                "INSERT INTO operation_event(tenant_id,operation_id,seq,event_type,schema_version,occurred_at,redacted_payload) "
                        + "VALUES (?, ?, 1, 'created', 1, now(), '{}')",
                TestDb.TEST_DB, seed.tenantA(), seed.operationId());

        try (Connection connection = DriverManager.getConnection(TestDb.conn(TestDb.TEST_DB));
             Statement setRole = connection.createStatement()) {
            setRole.execute("SET ROLE payvouch_runtime");

            try (PreparedStatement update = connection.prepareStatement(
                    "UPDATE operation_event SET event_type='tampered' WHERE tenant_id=?")) {
                update.setObject(1, seed.tenantA());
                SQLException ex = assertThrows(SQLException.class, update::executeUpdate);
                assertEquals("42501", ex.getSQLState()); // insufficient_privilege
            }

            try (PreparedStatement delete = connection.prepareStatement(
                    "DELETE FROM operation_event WHERE tenant_id=?")) {
                delete.setObject(1, seed.tenantA());
                SQLException ex = assertThrows(SQLException.class, delete::executeUpdate);
                assertEquals("42501", ex.getSQLState());
            }
        }
    }

    @Test
    void runtimeRoleCanInsertEvents() throws Exception {
        Seed seed = seed();
        try (Connection connection = DriverManager.getConnection(TestDb.conn(TestDb.TEST_DB));
             Statement setRole = connection.createStatement()) {
            setRole.execute("SET ROLE payvouch_runtime");
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO operation_event(tenant_id,operation_id,seq,event_type,schema_version,occurred_at,redacted_payload) "
                            + "VALUES (?, ?, 1, 'created', 1, now(), '{}')")) {
                insert.setObject(1, seed.tenantA());
                insert.setObject(2, seed.operationId());
                assertEquals(1, insert.executeUpdate());
            }
        }
    }
}
