package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.evidence.Checkpoint;
import dev.payvouch.core.evidence.CheckpointSigner;
import dev.payvouch.core.evidence.EvidenceChain;
import dev.payvouch.core.evidence.EvidenceEntry;
import dev.payvouch.core.evidence.FileCheckpointStore;
import dev.payvouch.core.evidence.VerifyResult;
import dev.payvouch.core.evidence.VerifyStatus;
import dev.payvouch.core.storage.TenantContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PublicKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P2.1-S1-U/I/S: tamper-evident evidence log and signed checkpoints. */
class EvidenceLogTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private static TenantContext newTenant() throws Exception {
        UUID tenantId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        return TenantContext.create(tenantId);
    }

    private static PostgresEvidenceLog log() {
        return new PostgresEvidenceLog(TestDb.conn(TestDb.TEST_DB));
    }

    @Test
    void chainAndVerifyUnit() {
        UUID tenant = UUID.randomUUID();
        Instant now = Instant.now();
        EvidenceEntry e1 = EvidenceEntry.create(1, tenant, "op.created", 1, now, now, "{}",
                EvidenceEntry.GENESIS_HASH);
        EvidenceEntry e2 = EvidenceEntry.create(2, tenant, "op.succeeded", 1, now, now, "{}",
                e1.entryHash());
        VerifyResult result = EvidenceChain.verify(List.of(e1, e2));
        assertEquals(VerifyStatus.OK, result.status());
    }

    @Test
    void appendAndVerifyOnRealStorage() throws Exception {
        TenantContext tenant = newTenant();
        PostgresEvidenceLog log = log();
        log.append(tenant, "op.created", "{\"a\":1}", null).join();
        log.append(tenant, "op.succeeded", "{\"a\":2}", null).join();
        VerifyResult result = log.verify(tenant, null, null).join();
        assertEquals(VerifyStatus.OK, result.status());
    }

    @Test
    void editIsDetected() throws Exception {
        TenantContext tenant = newTenant();
        PostgresEvidenceLog log = log();
        log.append(tenant, "op.created", "{\"a\":1}", null).join();
        log.append(tenant, "op.succeeded", "{\"a\":2}", null).join();
        // Tamper directly as superuser (runtime role cannot).
        TestDb.exec("UPDATE evidence_entry SET redacted_payload='{\"a\":999}' WHERE tenant_id=? AND seq=1",
                TestDb.TEST_DB, tenant.tenantId());
        VerifyResult result = log.verify(tenant, null, null).join();
        assertEquals(VerifyStatus.TAMPERED, result.status());
        assertEquals(1L, result.firstBadSeq());
    }

    @Test
    void deleteIsDetected() throws Exception {
        TenantContext tenant = newTenant();
        PostgresEvidenceLog log = log();
        log.append(tenant, "op.created", "{}", null).join();
        log.append(tenant, "op.succeeded", "{}", null).join();
        TestDb.exec("DELETE FROM evidence_entry WHERE tenant_id=? AND seq=1",
                TestDb.TEST_DB, tenant.tenantId());
        VerifyResult result = log.verify(tenant, null, null).join();
        assertEquals(VerifyStatus.TAMPERED, result.status());
    }

    @Test
    void reorderIsDetected() throws Exception {
        TenantContext tenant = newTenant();
        PostgresEvidenceLog log = log();
        log.append(tenant, "op.created", "{}", null).join();
        log.append(tenant, "op.succeeded", "{}", null).join();
        List<EvidenceEntry> entries = log.read(tenant).join();
        // Simulate a reorder attack: swap the hash linkage between the two entries.
        EvidenceEntry e0 = entries.get(0);
        EvidenceEntry e1 = entries.get(1);
        List<EvidenceEntry> tampered = List.of(
                new EvidenceEntry(e0.seq(), e0.tenantId(), e0.eventType(), e0.schemaVersion(),
                        e0.occurredAt(), e0.recordedAt(), e0.redactedPayload(),
                        e1.entryHash(), e0.entryHash()),
                new EvidenceEntry(e1.seq(), e1.tenantId(), e1.eventType(), e1.schemaVersion(),
                        e1.occurredAt(), e1.recordedAt(), e1.redactedPayload(),
                        e0.entryHash(), e1.entryHash()));
        VerifyResult result = EvidenceChain.verify(tampered);
        assertEquals(VerifyStatus.TAMPERED, result.status());
    }

    @Test
    void wholeChainReplacementDetectedAgainstCheckpoint() throws Exception {
        TenantContext tenant = newTenant();
        PostgresEvidenceLog log = log();
        log.append(tenant, "op.created", "{}", null).join();
        List<EvidenceEntry> entries = log.read(tenant).join();
        String head = entries.get(entries.size() - 1).entryHash();

        // Sign a checkpoint and store it outside the database.
        PublicKey[] publicKeyOut = new PublicKey[1];
        CheckpointSigner signer = CheckpointSigner.createTestKey(publicKeyOut, "test-key");
        Checkpoint checkpoint = signer.sign(tenant.tenantId(), 1, head, Instant.now());
        FileCheckpointStore store = new FileCheckpointStore(
                Files.createTempDirectory("pv-checkpoints-").toString());
        store.save(checkpoint);

        // Replace the whole chain with a freshly computed valid chain (different head).
        TestDb.exec("DELETE FROM evidence_entry WHERE tenant_id=?", TestDb.TEST_DB, tenant.tenantId());
        log.append(tenant, "op.created", "{}", null).join(); // new chain
        // Force a different head by appending a second entry.
        log.append(tenant, "op.succeeded", "{}", null).join();

        VerifyResult result = log.verify(tenant, store, publicKeyOut[0]).join();
        // Chain itself is valid, but head differs from checkpoint -> tampered.
        assertEquals(VerifyStatus.TAMPERED, result.status());
        assertEquals("chain head does not match checkpoint", result.reason());
    }

    @Test
    void checkpointSignatureVerifies() {
        PublicKey[] publicKeyOut = new PublicKey[1];
        CheckpointSigner signer = CheckpointSigner.createTestKey(publicKeyOut, "test-key");
        Checkpoint cp = signer.sign(UUID.randomUUID(), 1, EvidenceEntry.GENESIS_HASH, Instant.now());
        assertTrue(CheckpointSigner.verify(cp, publicKeyOut[0]));
        Checkpoint tampered = new Checkpoint(cp.tenantId(), cp.seq(), "a".repeat(64),
                cp.signedAt(), cp.signerId(), cp.signature());
        assertTrue(!CheckpointSigner.verify(tampered, publicKeyOut[0]));
    }
}
