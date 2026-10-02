package com.terrascope.data;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Terminal sessions with their command counts and, only for accounts that switched it on, the
 * text of commands. Every query is limited to one account. Stateless.
 */
public final class TerminalStore {

    /**
     * @param closedAt null while the terminal is open, or when the app ended without closing it
     */
    public record Session(String terminalId, Instant openedAt, Instant closedAt, int commandCount) {
    }

    /** A command as it was submitted. */
    public record Command(String terminalId, Instant at, String commandLine) {
    }

    void open(Connection connection, long userId, String terminalId, Instant at) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO terminal_sessions (user_id, terminal_id, opened_at) VALUES (?, ?, ?)
                ON CONFLICT (user_id, terminal_id) DO NOTHING""")) {
            insert.setLong(1, userId);
            insert.setString(2, terminalId);
            insert.setLong(3, EpochNanos.of(at));
            insert.executeUpdate();
        }
    }

    /** Counts one more command for a session that is stored; does nothing for one that is not. */
    void countCommand(Connection connection, long userId, String terminalId) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement("""
                UPDATE terminal_sessions SET command_count = command_count + 1
                WHERE user_id = ? AND terminal_id = ?""")) {
            update.setLong(1, userId);
            update.setString(2, terminalId);
            update.executeUpdate();
        }
    }

    /**
     * Stores the end of a session and its final command count. A session whose opening was not
     * stored is stored now, as opened when it was closed.
     *
     * @return when the session was opened, as stored; empty, and nothing changed, when the
     *         session had been closed before
     */
    Optional<Instant> close(Connection connection, long userId, String terminalId, Instant closedAt,
                            int commandCount) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT closed_at FROM terminal_sessions WHERE user_id = ? AND terminal_id = ?")) {
            select.setLong(1, userId);
            select.setString(2, terminalId);
            try (ResultSet row = select.executeQuery()) {
                if (row.next() && Rows.instantOrNull(row, "closed_at") != null) {
                    return Optional.empty();
                }
            }
        }
        try (PreparedStatement upsert = connection.prepareStatement("""
                INSERT INTO terminal_sessions (user_id, terminal_id, opened_at, closed_at, command_count)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (user_id, terminal_id) DO UPDATE SET
                    closed_at = excluded.closed_at,
                    command_count = excluded.command_count""")) {
            upsert.setLong(1, userId);
            upsert.setString(2, terminalId);
            upsert.setLong(3, EpochNanos.of(closedAt));
            upsert.setLong(4, EpochNanos.of(closedAt));
            upsert.setInt(5, commandCount);
            upsert.executeUpdate();
        }
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT opened_at FROM terminal_sessions WHERE user_id = ? AND terminal_id = ?")) {
            select.setLong(1, userId);
            select.setString(2, terminalId);
            try (ResultSet row = select.executeQuery()) {
                row.next();
                return Optional.of(EpochNanos.toInstant(row.getLong(1)));
            }
        }
    }

    void storeCommand(Connection connection, long userId, String terminalId, Instant at, String commandLine)
            throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO terminal_commands (user_id, terminal_id, at, command_line) VALUES (?, ?, ?, ?)")) {
            insert.setLong(1, userId);
            insert.setString(2, terminalId);
            insert.setLong(3, EpochNanos.of(at));
            insert.setString(4, commandLine);
            insert.executeUpdate();
        }
    }

    /** Sessions opened at or after {@code since}, oldest first. */
    public List<Session> openedSince(Connection connection, long userId, Instant since) throws SQLException {
        List<Session> sessions = new ArrayList<>();
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT terminal_id, opened_at, closed_at, command_count FROM terminal_sessions
                WHERE user_id = ? AND opened_at >= ?
                ORDER BY opened_at, id""")) {
            select.setLong(1, userId);
            select.setLong(2, EpochNanos.of(since));
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    sessions.add(new Session(
                            rows.getString("terminal_id"),
                            EpochNanos.toInstant(rows.getLong("opened_at")),
                            Rows.instantOrNull(rows, "closed_at"),
                            rows.getInt("command_count")));
                }
            }
        }
        return sessions;
    }

    /** The text of every stored command, oldest first. */
    public List<Command> commands(Connection connection, long userId) throws SQLException {
        List<Command> commands = new ArrayList<>();
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT terminal_id, at, command_line FROM terminal_commands
                WHERE user_id = ? ORDER BY at, id""")) {
            select.setLong(1, userId);
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    commands.add(new Command(rows.getString(1), EpochNanos.toInstant(rows.getLong(2)),
                            rows.getString(3)));
                }
            }
        }
        return commands;
    }

    public void deleteAll(Connection connection, long userId) throws SQLException {
        try (PreparedStatement sessions = connection.prepareStatement(
                "DELETE FROM terminal_sessions WHERE user_id = ?");
             PreparedStatement commands = connection.prepareStatement(
                     "DELETE FROM terminal_commands WHERE user_id = ?")) {
            sessions.setLong(1, userId);
            sessions.executeUpdate();
            commands.setLong(1, userId);
            commands.executeUpdate();
        }
    }
}
