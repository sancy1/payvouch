package dev.payvouch.storage.postgres;

import dev.payvouch.core.evidence.Checkpoint;
import dev.payvouch.core.evidence.CheckpointSigner;
import dev.payvouch.core.evidence.EvidenceChain;
import dev.payvouch.core.evidence.EvidenceEntry;
import dev.payvouch.core.evidence.FileCheckpointStore;
import dev.payvouch.core.evidence.VerifyResult;
import dev.payvouch.core.evidence.VerifyStatus;
import dev.payvouch.core.storage.TenantContext;
import java.security.PublicKey;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/**
 * Append-only evidence log backed by PostgreSQL (specification/evidence.md).
 * Entries are hash-linked per tenant; the runtime role cannot update or delete.
 */
public final class PostgresEvidenceLog {
    private final DataSource dataSource;
    private final String connectionString;

    public PostgresEvidenceLog(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public PostgresEvidenceLog(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    /** Appends an entry, computing prev_hash from the current head. Returns the stored entry. */
    public CompletableFuture<EvidenceEntry> append(TenantContext tenant, String eventType,
                                                   String redactedPayload, Instant occurredAt) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    // Serialize seq allocation per tenant: advisory lock.
                    try (PreparedStatement lockCmd = c.prepareStatement(
                            "SELECT pg_advisory_xact_lock(hashtext(?::text))")) {
                        lockCmd.setString(1, tenant.tenantId().toString());
                        lockCmd.executeQuery().close();
                    }

                    long seq;
                    String prevHash;
                    try (PreparedStatement head = c.prepareStatement(
                            "SELECT seq, entry_hash FROM evidence_entry WHERE tenant_id=? ORDER BY seq DESC LIMIT 1 FOR UPDATE")) {
                        head.setObject(1, tenant.tenantId());
                        try (ResultSet rs = head.executeQuery()) {
                            if (rs.next()) {
                                seq = rs.getLong(1) + 1;
                                prevHash = rs.getString(2);
                            } else {
                                seq = 1;
                                prevHash = EvidenceEntry.GENESIS_HASH;
                            }
                        }
                    }

                    Instant now = Instant.now();
                    EvidenceEntry entry = EvidenceEntry.create(seq, tenant.tenantId(), eventType, 1,
                            occurredAt != null ? occurredAt : now, now, redactedPayload, prevHash);

                    try (PreparedStatement insert = c.prepareStatement(
                            "INSERT INTO evidence_entry "
                                    + "(tenant_id, seq, event_type, schema_version, occurred_at, recorded_at, redacted_payload, prev_hash, entry_hash) "
                                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                        insert.setObject(1, tenant.tenantId());
                        insert.setLong(2, entry.seq());
                        insert.setString(3, entry.eventType());
                        insert.setInt(4, entry.schemaVersion());
                        insert.setTimestamp(5, Timestamp.from(entry.occurredAt()));
                        insert.setTimestamp(6, Timestamp.from(entry.recordedAt()));
                        insert.setString(7, entry.redactedPayload());
                        insert.setString(8, entry.prevHash());
                        insert.setString(9, entry.entryHash());
                        insert.executeUpdate();
                    }

                    c.commit();
                    return entry;
                } catch (SQLException e) {
                    try { c.rollback(); } catch (SQLException ignored) { }
                    throw new IllegalStateException("evidence append failed", e);
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("evidence append failed", e);
            }
        });
    }

    /** Reads all entries for a tenant in seq order. */
    public CompletableFuture<List<EvidenceEntry>> read(TenantContext tenant) {
        return CompletableFuture.supplyAsync(() -> {
            List<EvidenceEntry> entries = new ArrayList<>();
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT seq, tenant_id, event_type, schema_version, occurred_at, recorded_at, redacted_payload::text, prev_hash, entry_hash "
                                 + "FROM evidence_entry WHERE tenant_id=? ORDER BY seq")) {
                ps.setObject(1, tenant.tenantId());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        entries.add(new EvidenceEntry(
                                rs.getLong(1), rs.getObject(2, UUID.class), rs.getString(3),
                                rs.getInt(4), rs.getTimestamp(5).toInstant(), rs.getTimestamp(6).toInstant(),
                                rs.getString(7), rs.getString(8), rs.getString(9)));
                    }
                }
            } catch (SQLException e) {
                throw new IllegalStateException("evidence read failed", e);
            }
            return entries;
        });
    }

    /** Verifies the chain and, if a checkpoint store is given, the head against the latest checkpoint. */
    public CompletableFuture<VerifyResult> verify(TenantContext tenant,
                                                  FileCheckpointStore checkpoints,
                                                  PublicKey checkpointPublicKey) {
        return read(tenant).thenApply(entries -> {
            VerifyResult chain = EvidenceChain.verify(entries);
            if (chain.status() == VerifyStatus.TAMPERED) return chain;

            if (checkpoints != null && checkpointPublicKey != null) {
                Checkpoint latest = checkpoints.latest(tenant.tenantId());
                if (latest != null) {
                    if (!CheckpointSigner.verify(latest, checkpointPublicKey))
                        return new VerifyResult(VerifyStatus.TAMPERED, latest.seq(),
                                "checkpoint signature invalid");
                    String head = !entries.isEmpty()
                            ? entries.get(entries.size() - 1).entryHash()
                            : EvidenceEntry.GENESIS_HASH;
                    if (!latest.headHash().equals(head))
                        return new VerifyResult(VerifyStatus.TAMPERED, latest.seq(),
                                "chain head does not match checkpoint");
                }
            }
            return chain;
        });
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
