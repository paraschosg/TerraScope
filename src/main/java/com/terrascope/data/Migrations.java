package com.terrascope.data;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.List;

/**
 * Brings the schema up to date. Every script in {@code migrations/} runs once, in order, in its
 * own transaction together with its row in {@code schema_version}; running again changes
 * nothing. A database written by a newer TerraScope is refused rather than guessed at.
 *
 * <p>A released script is never edited: a change to the schema is a new script with the next
 * number, added to {@link #SCRIPTS}.
 */
final class Migrations {

    private static final List<String> SCRIPTS = List.of(
            "V001__accounts.sql",
            "V002__records.sql",
            "V003__wifi.sql",
            "V004__web_reviews.sql");

    private Migrations() {
    }

    static int latestVersion() {
        return versionOf(SCRIPTS.getLast());
    }

    /**
     * @param connection in manual-commit mode with immediate transactions, so that two apps
     *                   opening the same database cannot both apply a script
     */
    static void apply(Connection connection, Clock clock) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS schema_version (
                        version    INTEGER PRIMARY KEY,
                        script     TEXT    NOT NULL,
                        applied_at INTEGER NOT NULL
                    )""");
        }
        connection.commit();

        int stored = storedVersion(connection);
        connection.commit();
        if (stored > latestVersion()) {
            throw new SQLException("The database has schema version " + stored + ", this TerraScope knows "
                    + latestVersion() + ". It was written by a newer version of TerraScope.");
        }
        for (String script : SCRIPTS) {
            applyOnce(connection, script, clock);
        }
    }

    private static void applyOnce(Connection connection, String script, Clock clock) throws SQLException {
        int version = versionOf(script);
        try {
            if (storedVersion(connection) < version) {
                try (Statement statement = connection.createStatement()) {
                    for (String sql : SqlScript.statements(read(script))) {
                        statement.executeUpdate(sql);
                    }
                }
                try (PreparedStatement insert = connection.prepareStatement(
                        "INSERT INTO schema_version (version, script, applied_at) VALUES (?, ?, ?)")) {
                    insert.setInt(1, version);
                    insert.setString(2, script);
                    insert.setLong(3, EpochNanos.of(clock.instant()));
                    insert.executeUpdate();
                }
            }
            connection.commit();
        } catch (SQLException e) {
            connection.rollback();
            throw new SQLException("Migration " + script + " failed: " + e.getMessage(), e);
        }
    }

    private static int storedVersion(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet row = statement.executeQuery("SELECT COALESCE(MAX(version), 0) FROM schema_version")) {
            return row.next() ? row.getInt(1) : 0;
        }
    }

    private static int versionOf(String script) {
        return Integer.parseInt(script.substring(1, script.indexOf("__")));
    }

    private static String read(String script) throws SQLException {
        try (InputStream in = Migrations.class.getResourceAsStream("migrations/" + script)) {
            if (in == null) {
                throw new SQLException("Migration script " + script + " is missing from the application");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new SQLException("Migration script " + script + " cannot be read", e);
        }
    }
}
