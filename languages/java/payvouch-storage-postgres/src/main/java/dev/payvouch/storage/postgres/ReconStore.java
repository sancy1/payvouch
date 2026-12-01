package dev.payvouch.storage.postgres;

import dev.payvouch.core.reconciliation.ReconBreak;
import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/** Reconciliation store (PV-18). Imports settlement files, records breaks. */
public final class ReconStore {
    private final DataSource dataSource;
    private final String connectionString;

    public ReconStore(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public ReconStore(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    public record BreakSummary(String classification, String state, int count) { }

    public CompletableFuture<UUID> recordImport(TenantContext tenant, UUID importId,
                                                String source, String filename, int recordCount) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "INSERT INTO recon_import (tenant_id, import_id, source, filename, record_count) "
                                 + "VALUES (?, ?, ?, ?, ?)")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, importId);
                ps.setString(3, source);
                ps.setString(4, filename);
                ps.setInt(5, recordCount);
                ps.executeUpdate();
                return importId;
            } catch (SQLException e) {
                throw new IllegalStateException("record import failed", e);
            }
        });
    }

    public CompletableFuture<UUID> recordBreak(TenantContext tenant, UUID importId, ReconBreak b) {
        UUID breakId = UUID.randomUUID();
        String evidenceJson = "{\"evidence\":\"" + escapeJson(b.evidence()) + "\"}";
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "INSERT INTO recon_break (tenant_id, break_id, import_id, classification, owner, age_days, reference, amount_minor, currency, evidence, state) "
                                 + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, 'OPEN')")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, breakId);
                if (importId != null) ps.setObject(3, importId);
                else ps.setNull(3, Types.OTHER);
                ps.setString(4, b.classification());
                ps.setString(5, b.owner());
                ps.setInt(6, b.ageDays());
                if (b.reference() != null) ps.setString(7, b.reference());
                else ps.setNull(7, Types.VARCHAR);
                if (b.amountMinor() != null) ps.setLong(8, b.amountMinor());
                else ps.setNull(8, Types.BIGINT);
                if (b.currency() != null) ps.setString(9, b.currency());
                else ps.setNull(9, Types.VARCHAR);
                ps.setString(10, evidenceJson);
                ps.executeUpdate();
                return breakId;
            } catch (SQLException e) {
                throw new IllegalStateException("record break failed", e);
            }
        });
    }

    public CompletableFuture<List<BreakSummary>> breakSummary(TenantContext tenant) {
        return CompletableFuture.supplyAsync(() -> {
            List<BreakSummary> result = new ArrayList<>();
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT classification, state, COUNT(*) FROM recon_break "
                                 + "WHERE tenant_id=? GROUP BY classification, state ORDER BY classification")) {
                ps.setObject(1, tenant.tenantId());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        result.add(new BreakSummary(rs.getString(1), rs.getString(2), rs.getInt(3)));
                    }
                }
            } catch (SQLException e) {
                throw new IllegalStateException("break summary failed", e);
            }
            return result;
        });
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) sb.append(String.format("\\u%04x", (int) ch));
                    else sb.append(ch);
                }
            }
        }
        return sb.toString();
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
