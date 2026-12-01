package dev.payvouch.storage.postgres;

import dev.payvouch.core.ledger.LedgerAccount;
import dev.payvouch.core.ledger.LedgerJournal;
import dev.payvouch.core.ledger.LedgerLine;
import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/**
 * Double-entry append-only ledger (PV-13). Journals are posted atomically; the database
 * enforces balance per currency via a deferred constraint trigger. Corrections are new
 * reversal entries. Runtime role: INSERT and SELECT only.
 */
public final class LedgerStore {
    private final DataSource dataSource;
    private final String connectionString;

    public LedgerStore(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public LedgerStore(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    public CompletableFuture<Void> ensureAccount(TenantContext tenant, LedgerAccount account) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "INSERT INTO ledger_account (tenant_id, account_id, kind, currency) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, account.accountId());
                ps.setString(3, account.kind().name().toUpperCase(Locale.ROOT));
                ps.setString(4, account.currency());
                ps.executeUpdate();
            } catch (SQLException e) {
                throw new IllegalStateException("ensure account failed", e);
            }
        });
    }

    /** Posts a journal atomically. Throws if unbalanced (deferred trigger) or duplicate business_event_id. */
    public CompletableFuture<Void> post(TenantContext tenant, LedgerJournal journal) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    try (PreparedStatement j = c.prepareStatement(
                            "INSERT INTO ledger_journal (tenant_id, journal_id, business_event_id, description, reversal_of) VALUES (?, ?, ?, ?, ?)")) {
                        j.setObject(1, tenant.tenantId());
                        j.setObject(2, journal.journalId());
                        j.setString(3, journal.businessEventId());
                        j.setString(4, journal.description());
                        if (journal.reversalOf() != null) j.setObject(5, journal.reversalOf());
                        else j.setNull(5, Types.OTHER);
                        j.executeUpdate();
                    }

                    int lineNo = 1;
                    for (LedgerLine line : journal.lines()) {
                        try (PreparedStatement l = c.prepareStatement(
                                "INSERT INTO ledger_line (tenant_id, journal_id, line_no, account_id, amount_minor, currency) VALUES (?, ?, ?, ?, ?, ?)")) {
                            l.setObject(1, tenant.tenantId());
                            l.setObject(2, journal.journalId());
                            l.setInt(3, lineNo++);
                            l.setObject(4, line.accountId());
                            l.setLong(5, line.amountMinor());
                            l.setString(6, line.currency());
                            l.executeUpdate();
                        }
                    }

                    c.commit(); // deferred trigger fires here
                } catch (SQLException e) {
                    try { c.rollback(); } catch (SQLException ignored) { }
                    throw new IllegalStateException("post journal failed", e);
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("post journal failed", e);
            }
        });
    }

    /** Posts a reversal journal (negated lines) for an existing journal. Returns the reversal journal id. */
    public CompletableFuture<UUID> reverse(TenantContext tenant, UUID journalId,
                                           String businessEventId) {
        return get(tenant, journalId).thenCompose(original -> {
            if (original == null)
                return CompletableFuture.failedFuture(
                        new IllegalStateException("journal not found"));
            UUID reversalId = UUID.randomUUID();
            List<LedgerLine> negated = new ArrayList<>();
            for (LedgerLine l : original.lines()) {
                negated.add(new LedgerLine(l.accountId(), l.lineNo(), -l.amountMinor(), l.currency()));
            }
            LedgerJournal reversal = new LedgerJournal(reversalId, tenant.tenantId(), businessEventId,
                    "Reversal of " + journalId, journalId, negated);
            return post(tenant, reversal).thenApply(x -> reversalId);
        });
    }

    public CompletableFuture<LedgerJournal> get(TenantContext tenant, UUID journalId) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection()) {
                String businessEventId;
                String description;
                UUID reversalOf;
                try (PreparedStatement j = c.prepareStatement(
                        "SELECT business_event_id, description, reversal_of FROM ledger_journal WHERE tenant_id=? AND journal_id=?")) {
                    j.setObject(1, tenant.tenantId());
                    j.setObject(2, journalId);
                    try (ResultSet rs = j.executeQuery()) {
                        if (!rs.next()) return null;
                        businessEventId = rs.getString(1);
                        description = rs.getString(2);
                        reversalOf = rs.getObject(3, UUID.class);
                    }
                }

                List<LedgerLine> lines = new ArrayList<>();
                try (PreparedStatement l = c.prepareStatement(
                        "SELECT account_id, line_no, amount_minor, currency FROM ledger_line WHERE tenant_id=? AND journal_id=? ORDER BY line_no")) {
                    l.setObject(1, tenant.tenantId());
                    l.setObject(2, journalId);
                    try (ResultSet rs = l.executeQuery()) {
                        while (rs.next()) {
                            lines.add(new LedgerLine(rs.getObject(1, UUID.class), rs.getInt(2),
                                    rs.getLong(3), rs.getString(4)));
                        }
                    }
                }

                return new LedgerJournal(journalId, tenant.tenantId(), businessEventId,
                        description, reversalOf, lines);
            } catch (SQLException e) {
                throw new IllegalStateException("get journal failed", e);
            }
        });
    }

    /** Replays the ledger and returns balances per account and currency. */
    public CompletableFuture<Map<AccountCurrency, Long>> replayBalances(TenantContext tenant) {
        return CompletableFuture.supplyAsync(() -> {
            Map<AccountCurrency, Long> result = new HashMap<>();
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT account_id, currency, SUM(amount_minor) FROM ledger_line WHERE tenant_id=? GROUP BY account_id, currency")) {
                ps.setObject(1, tenant.tenantId());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        result.put(new AccountCurrency(rs.getObject(1, UUID.class), rs.getString(2)),
                                rs.getLong(3));
                    }
                }
            } catch (SQLException e) {
                throw new IllegalStateException("replay balances failed", e);
            }
            return result;
        });
    }

    /** Key for replay balances: account + currency. */
    public record AccountCurrency(UUID accountId, String currency) { }

    /** Export interface: all journals for a tenant, ordered by posted_at. */
    public CompletableFuture<List<LedgerJournal>> export(TenantContext tenant) {
        return CompletableFuture.supplyAsync(() -> {
            List<UUID> ids = new ArrayList<>();
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT journal_id FROM ledger_journal WHERE tenant_id=? ORDER BY posted_at, journal_id")) {
                ps.setObject(1, tenant.tenantId());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) ids.add(rs.getObject(1, UUID.class));
                }
            } catch (SQLException e) {
                throw new IllegalStateException("export journals failed", e);
            }
            List<LedgerJournal> journals = new ArrayList<>();
            for (UUID id : ids) {
                LedgerJournal journal = get(tenant, id).join();
                if (journal != null) journals.add(journal);
            }
            return journals;
        });
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
