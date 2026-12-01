package dev.payvouch.storage.postgres;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.payvouch.core.operations.ExecutionStateCodec;
import dev.payvouch.core.operations.Operation;
import dev.payvouch.core.operations.PublicRef;
import dev.payvouch.core.providers.ProviderAdapter;
import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.core.storage.TenantContext;
import dev.payvouch.core.webhooks.WebhookEvent;
import dev.payvouch.core.webhooks.WebhookSignatureVerifier;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/**
 * Secure webhook inbox: verifies signature over raw bytes before parsing, enforces a body
 * size limit, deduplicates by event identity, stores before processing, and confirms with
 * the provider before any state change. Never trusts amount or status from the body.
 */
public final class WebhookInbox {
    public static final int MAX_BODY_BYTES = 65536;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final DataSource dataSource;
    private final String connectionString;
    private final OperationStore operations;

    public WebhookInbox(DataSource dataSource, OperationStore operations) {
        this.dataSource = dataSource;
        this.connectionString = null;
        this.operations = operations;
    }

    public WebhookInbox(String connectionString, OperationStore operations) {
        this.dataSource = null;
        this.connectionString = connectionString;
        this.operations = operations;
    }

    /** Verifies, deduplicates and durably stores a webhook. Returns after the store (ack after durable store). */
    public CompletableFuture<WebhookReceipt> receive(TenantContext tenant, String providerId,
                                                     byte[] rawBody, Map<String, String> headers,
                                                     WebhookSignatureVerifier verifier) {
        if (rawBody.length > MAX_BODY_BYTES)
            return CompletableFuture.completedFuture(WebhookReceipt.rejected("body_too_large"));

        // Verify over raw bytes in constant time BEFORE parsing.
        if (!verifier.verify(rawBody, headers))
            return CompletableFuture.completedFuture(WebhookReceipt.rejected("forged_signature"));

        WebhookEvent evt = parseEvent(rawBody, providerId);
        if (evt == null)
            return CompletableFuture.completedFuture(WebhookReceipt.rejected("malformed_body"));

        byte[] bodyHash;
        try {
            bodyHash = MessageDigest.getInstance("SHA-256").digest(rawBody);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        String providerRef = evt.providerRequestRef() != null ? evt.providerRequestRef() : evt.providerRef();
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "INSERT INTO webhook_inbox (tenant_id, provider_id, event_key, provider_ref, body_sha256, status) "
                                 + "VALUES (?, ?, ?, ?, ?, 'RECEIVED') "
                                 + "ON CONFLICT (tenant_id, provider_id, event_key) DO UPDATE SET duplicate_count = webhook_inbox.duplicate_count + 1 "
                                 + "RETURNING (xmax = 0)")) {
                ps.setObject(1, tenant.tenantId());
                ps.setString(2, providerId);
                ps.setString(3, evt.eventId());
                if (providerRef != null) ps.setString(4, providerRef);
                else ps.setNull(4, java.sql.Types.VARCHAR);
                ps.setBytes(5, bodyHash);
                try (ResultSet rs = ps.executeQuery()) {
                    boolean inserted = rs.next() && rs.getBoolean(1);
                    return inserted ? WebhookReceipt.stored(evt.eventId())
                            : WebhookReceipt.duplicate(evt.eventId());
                }
            } catch (SQLException e) {
                throw new IllegalStateException("webhook store failed", e);
            }
        });
    }

    /**
     * Processes a stored webhook: confirms with the provider (status query) before changing
     * money state. The body is never trusted for amount or status.
     */
    public CompletableFuture<String> process(TenantContext tenant, String providerId, String eventKey,
                                             ProviderAdapter adapter, ProviderProfile profile) {
        return findOperation(tenant, providerId, eventKey)
                .thenCompose(operation -> {
                    if (operation == null) {
                        return setStatus(tenant, providerId, eventKey, "IGNORED")
                                .thenApply(x -> "IGNORED");
                    }
                    return setStatus(tenant, providerId, eventKey, "CONFIRMING")
                            .thenCompose(v -> {
                                OutcomeResolver resolver = dataSource != null
                                        ? new OutcomeResolver(operations, dataSource)
                                        : new OutcomeResolver(operations, connectionString);
                                return operations.getOperationState(tenant, operation.operationId())
                                        .thenCompose(before -> resolver.resolve(tenant, operation.operationId(),
                                                        adapter, profile)
                                                .thenCompose(finalState -> operations.getOperationState(
                                                                tenant, operation.operationId())
                                                        .thenCompose(after -> {
                                                            boolean changed = before != null && after != null
                                                                    && !before.executionState().equals(after.executionState());
                                                            return setStatus(tenant, providerId, eventKey,
                                                                            changed ? "APPLIED" : "IGNORED")
                                                                    .thenApply(x -> finalState);
                                                        })));
                            })
                            .exceptionally(ex -> {
                                setStatus(tenant, providerId, eventKey, "DEAD").join();
                                throw ex instanceof RuntimeException re ? re
                                        : new IllegalStateException(ex);
                            });
                });
    }

    /** Replays dead-lettered webhooks. */
    public CompletableFuture<Integer> replayDead(TenantContext tenant, String providerId,
                                                 ProviderAdapter adapter, ProviderProfile profile) {
        return CompletableFuture.supplyAsync(() -> {
            List<String> keys = new ArrayList<>();
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT event_key FROM webhook_inbox WHERE tenant_id=? AND provider_id=? AND status='DEAD'")) {
                ps.setObject(1, tenant.tenantId());
                ps.setString(2, providerId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) keys.add(rs.getString(1));
                }
            } catch (SQLException e) {
                throw new IllegalStateException("dead webhook query failed", e);
            }
            return keys;
        }).thenCompose(keys -> {
            CompletableFuture<Integer> chain = CompletableFuture.completedFuture(0);
            for (String key : keys) {
                chain = chain.thenCompose(count -> process(tenant, providerId, key, adapter, profile)
                        .thenApply(x -> count + 1));
            }
            return chain;
        });
    }

    private CompletableFuture<Operation> findOperation(TenantContext tenant, String providerId, String eventKey) {
        return CompletableFuture.supplyAsync(() -> {
            String providerRef;
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT provider_ref FROM webhook_inbox WHERE tenant_id=? AND provider_id=? AND event_key=?")) {
                ps.setObject(1, tenant.tenantId());
                ps.setString(2, providerId);
                ps.setString(3, eventKey);
                try (ResultSet rs = ps.executeQuery()) {
                    providerRef = rs.next() ? rs.getString(1) : null;
                }
            } catch (SQLException e) {
                throw new IllegalStateException("webhook lookup failed", e);
            }
            if (providerRef == null || providerRef.isEmpty()) return null;
            return providerRef;
        }).thenCompose(providerRef -> {
            if (providerRef == null) return CompletableFuture.completedFuture(null);
            return operations.resolveByProviderRequestRef(tenant, providerId, providerRef)
                    .thenCompose(byRequestRef -> {
                        if (byRequestRef != null) return CompletableFuture.completedFuture(byRequestRef);
                        return CompletableFuture.supplyAsync(() -> {
                            try (Connection c = openConnection();
                                 PreparedStatement ps = c.prepareStatement(
                                         "SELECT o.operation_id, o.public_ref, o.intent_id, o.intent_version, o.execution_state "
                                                 + "FROM operation o JOIN attempt a ON a.tenant_id=o.tenant_id AND a.operation_id=o.operation_id "
                                                 + "WHERE o.tenant_id=? AND a.provider_ref=? ORDER BY a.attempt_no DESC LIMIT 1")) {
                                ps.setObject(1, tenant.tenantId());
                                ps.setString(2, providerRef);
                                try (ResultSet rs = ps.executeQuery()) {
                                    if (!rs.next()) return null;
                                    return new Operation(rs.getObject(1, UUID.class),
                                            PublicRef.parse(rs.getString(2)), tenant.tenantId(),
                                            rs.getObject(3, UUID.class), rs.getInt(4),
                                            ExecutionStateCodec.fromStorageString(rs.getString(5)));
                                }
                            } catch (SQLException e) {
                                throw new IllegalStateException("operation lookup failed", e);
                            }
                        });
                    });
        });
    }

    private CompletableFuture<Void> setStatus(TenantContext tenant, String providerId, String eventKey,
                                              String status) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "UPDATE webhook_inbox SET status=?, processed_at=CASE WHEN ? IN ('APPLIED','IGNORED','DEAD') THEN now() ELSE processed_at END "
                                 + "WHERE tenant_id=? AND provider_id=? AND event_key=?")) {
                ps.setString(1, status);
                ps.setString(2, status);
                ps.setObject(3, tenant.tenantId());
                ps.setString(4, providerId);
                ps.setString(5, eventKey);
                ps.executeUpdate();
            } catch (SQLException e) {
                throw new IllegalStateException("webhook status update failed", e);
            }
        });
    }

    private static WebhookEvent parseEvent(byte[] rawBody, String providerId) {
        try {
            JsonNode root = MAPPER.readTree(rawBody);

            // Paystack shape: {"event":"charge.success","data":{"id":123,"reference":"..."}}.
            // Paystack sends no event id; dedup key is event name + transaction id.
            JsonNode data = root.path("data");
            if ("paystack".equalsIgnoreCase(providerId) && data.isObject()) {
                JsonNode ev = root.path("event");
                String eventType = ev.isTextual() ? ev.asText() : null;
                String dataId = null;
                JsonNode idEl = data.path("id");
                if (idEl.isNumber()) dataId = idEl.asText();
                else if (idEl.isTextual()) dataId = idEl.asText();
                JsonNode refEl = data.path("reference");
                String reference = refEl.isTextual() ? refEl.asText() : null;
                if (eventType == null || eventType.isEmpty() || dataId == null || dataId.isEmpty())
                    return null;
                return new WebhookEvent(eventType + ":" + dataId, reference, null, eventType);
            }

            String eventKey = firstText(root, "eventId", "id", "event_id");
            if (eventKey == null || eventKey.isEmpty()) return null;
            return new WebhookEvent(eventKey,
                    firstText(root, "providerRequestRef", "reference", "provider_request_ref"),
                    firstText(root, "providerRef", "provider_ref"),
                    firstText(root, "eventType", "type", "event_type"));
        } catch (Exception e) {
            return null;
        }
    }

    private static String firstText(JsonNode root, String... names) {
        for (String name : names) {
            JsonNode v = root.path(name);
            if (v.isTextual()) return v.asText();
        }
        return null;
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
