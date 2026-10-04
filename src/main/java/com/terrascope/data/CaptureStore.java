package com.terrascope.data;

import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.capture.CaptureSummary;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Capture summaries as stored: counts and names, never packet contents. Every query is limited
 * to one account. Stateless apart from the JSON codec.
 */
public final class CaptureStore {

    /** How much was captured. Sizes are bytes. */
    public record Volume(long sessions, long packets, long bytes) {
    }

    private final RecordJson json;

    public CaptureStore(RecordJson json) {
        this.json = json;
    }

    /**
     * Where a summary was stored.
     *
     * @param captureId the id of the capture in the history
     * @param replaced  true when an earlier summary of the same session was replaced
     */
    record Stored(long captureId, boolean replaced) {
    }

    /**
     * Stores the summary of a session, replacing an earlier summary of the same session. The
     * file the session was saved to is kept unless the new summary names one.
     */
    Stored store(Connection connection, long userId, CaptureSummary summary) throws SQLException {
        boolean replaced = idOf(connection, userId, summary.sessionId()).isPresent();
        try (PreparedStatement upsert = connection.prepareStatement("""
                INSERT INTO captures (user_id, session_id, started_at, packets, bytes, saved_file, summary_json)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id, session_id) DO UPDATE SET
                    started_at = excluded.started_at,
                    packets = excluded.packets,
                    bytes = excluded.bytes,
                    saved_file = COALESCE(excluded.saved_file, saved_file),
                    summary_json = excluded.summary_json""")) {
            upsert.setLong(1, userId);
            upsert.setString(2, summary.sessionId());
            upsert.setLong(3, EpochNanos.of(summary.startedAt()));
            upsert.setLong(4, summary.packets());
            upsert.setLong(5, summary.bytes());
            upsert.setString(6, summary.savedFile());
            upsert.setString(7, json.write(summary));
            upsert.executeUpdate();
        }
        return new Stored(idOf(connection, userId, summary.sessionId()).orElseThrow(), replaced);
    }

    private static Optional<Long> idOf(Connection connection, long userId, String sessionId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT id FROM captures WHERE user_id = ? AND session_id = ?")) {
            select.setLong(1, userId);
            select.setString(2, sessionId);
            try (ResultSet row = select.executeQuery()) {
                return row.next() ? Optional.of(row.getLong(1)) : Optional.empty();
            }
        }
    }

    /** @return false when no summary of that session is stored for this account */
    boolean storeSavedFile(Connection connection, long userId, String sessionId, String file) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE captures SET saved_file = ? WHERE user_id = ? AND session_id = ?")) {
            update.setString(1, file);
            update.setLong(2, userId);
            update.setString(3, sessionId);
            return update.executeUpdate() > 0;
        }
    }

    /** How many capture summaries the account has. */
    public long count(Connection connection, long userId) throws SQLException {
        return Rows.countOf(connection, "captures", userId);
    }

    /** Newest first; summaries that cannot be read any more are left out. */
    public List<CaptureRecord> list(Connection connection, long userId, int limit, int offset) throws SQLException {
        if (limit <= 0) {
            return List.of();
        }
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT id, saved_file, summary_json FROM captures WHERE user_id = ?
                ORDER BY started_at DESC, id DESC LIMIT ? OFFSET ?""")) {
            select.setLong(1, userId);
            select.setInt(2, limit);
            select.setInt(3, Math.max(0, offset));
            return records(select);
        }
    }

    public Optional<CaptureRecord> byId(Connection connection, long userId, long captureId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT id, saved_file, summary_json FROM captures WHERE user_id = ? AND id = ?")) {
            select.setLong(1, userId);
            select.setLong(2, captureId);
            return records(select).stream().findFirst();
        }
    }

    /** Captures that started at or after {@code since}, oldest first. */
    public List<CaptureRecord> startedSince(Connection connection, long userId, Instant since)
            throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT id, saved_file, summary_json FROM captures WHERE user_id = ? AND started_at >= ?
                ORDER BY started_at, id""")) {
            select.setLong(1, userId);
            select.setLong(2, EpochNanos.of(since));
            return records(select);
        }
    }

    /** Sessions, packets and bytes of the captures that started at or after {@code since}. */
    public Volume volumeSince(Connection connection, long userId, Instant since) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT COUNT(*), COALESCE(SUM(packets), 0), COALESCE(SUM(bytes), 0)
                FROM captures WHERE user_id = ? AND started_at >= ?""")) {
            select.setLong(1, userId);
            select.setLong(2, EpochNanos.of(since));
            try (ResultSet row = select.executeQuery()) {
                row.next();
                return new Volume(row.getLong(1), row.getLong(2), row.getLong(3));
            }
        }
    }

    public boolean delete(Connection connection, long userId, long captureId) throws SQLException {
        try (PreparedStatement delete = connection.prepareStatement(
                "DELETE FROM captures WHERE user_id = ? AND id = ?")) {
            delete.setLong(1, userId);
            delete.setLong(2, captureId);
            return delete.executeUpdate() > 0;
        }
    }

    public void deleteAll(Connection connection, long userId) throws SQLException {
        try (PreparedStatement delete = connection.prepareStatement("DELETE FROM captures WHERE user_id = ?")) {
            delete.setLong(1, userId);
            delete.executeUpdate();
        }
    }

    private List<CaptureRecord> records(PreparedStatement select) throws SQLException {
        List<CaptureRecord> records = new ArrayList<>();
        try (ResultSet rows = select.executeQuery()) {
            while (rows.next()) {
                long id = rows.getLong("id");
                String savedFile = rows.getString("saved_file");
                json.read(rows.getString("summary_json"), CaptureSummary.class)
                        .map(summary -> savedFile == null ? summary : summary.withSavedFile(savedFile))
                        .ifPresent(summary -> records.add(new CaptureRecord(id, summary)));
            }
        }
        return records;
    }
}
