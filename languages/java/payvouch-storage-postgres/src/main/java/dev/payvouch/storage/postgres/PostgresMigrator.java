package dev.payvouch.storage.postgres;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import javax.sql.DataSource;

/**
 * Applies ordered SQL migrations from a directory, each in its own transaction,
 * tracked in schema_migrations. Re-running applies nothing (T-P1.2-S2-S).
 */
public final class PostgresMigrator {
    private final DataSource dataSource;
    private final String connectionString;
    private final String migrationsDirectory;

    public PostgresMigrator(DataSource dataSource, String migrationsDirectory) {
        this.dataSource = dataSource;
        this.connectionString = null;
        this.migrationsDirectory = migrationsDirectory;
    }

    public PostgresMigrator(String connectionString, String migrationsDirectory) {
        this.dataSource = null;
        this.connectionString = connectionString;
        this.migrationsDirectory = migrationsDirectory;
    }

    /** Returns the versions applied by this run (empty when already up to date). */
    public List<String> applyPending() {
        List<Path> files;
        try (Stream<Path> stream = Files.list(Path.of(migrationsDirectory))) {
            files = stream.filter(f -> f.getFileName().toString().endsWith(".sql"))
                    .sorted(Comparator.comparing(f -> f.getFileName().toString()))
                    .toList();
        } catch (IOException e) {
            throw new IllegalStateException("cannot list migrations: " + e.getMessage(), e);
        }
        List<String> applied = new ArrayList<>();

        try (Connection connection = openConnection()) {
            for (Path file : files) {
                String version = file.getFileName().toString().replaceFirst("\\.sql$", "");
                if (isApplied(connection, version)) continue;

                String sql;
                try {
                    sql = Files.readString(file);
                } catch (IOException e) {
                    throw new IllegalStateException("cannot read " + file + ": " + e.getMessage(), e);
                }
                boolean previousAutoCommit = connection.getAutoCommit();
                connection.setAutoCommit(false);
                try (var statement = connection.createStatement()) {
                    statement.execute(sql);
                    try (PreparedStatement mark = connection.prepareStatement(
                            "INSERT INTO schema_migrations (version) VALUES (?)")) {
                        mark.setString(1, version);
                        mark.executeUpdate();
                    }
                    connection.commit();
                    applied.add(version);
                } catch (SQLException | RuntimeException e) {
                    try { connection.rollback(); } catch (SQLException ignored) { }
                    throw e instanceof RuntimeException re ? re
                            : new IllegalStateException("migration " + version + " failed", e);
                } finally {
                    connection.setAutoCommit(previousAutoCommit);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("migration connection failed", e);
        }
        return applied;
    }

    private boolean isApplied(Connection connection, String version) throws SQLException {
        // schema_migrations may not exist yet on the very first run; the first migration creates it,
        // so a missing table means nothing is applied.
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT EXISTS (SELECT 1 FROM schema_migrations WHERE version = ?)")) {
            ps.setString(1, version);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        } catch (SQLException e) {
            if ("42P01".equals(e.getSQLState())) return false; // undefined_table
            throw e;
        }
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
