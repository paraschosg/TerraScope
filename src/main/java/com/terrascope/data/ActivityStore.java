package com.terrascope.data;

import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.insights.ActivityKind;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** The activity log of an account. Every query is limited to one account. Stateless. */
public final class ActivityStore {

    /**
     * @param detail      may be empty
     * @param referenceId id of the scan or capture the entry points to, or null
     */
    public void append(Connection connection, long userId, Instant at, ActivityKind kind, String title,
                       String detail, Long referenceId) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO activity (user_id, at, kind, title, detail, reference_id)
                VALUES (?, ?, ?, ?, ?, ?)""")) {
            insert.setLong(1, userId);
            insert.setLong(2, EpochNanos.of(at));
            insert.setString(3, kind.name());
            insert.setString(4, title);
            insert.setString(5, detail == null ? "" : detail);
            insert.setObject(6, referenceId);
            insert.executeUpdate();
        }
    }

    /** Newest first. */
    public List<ActivityEntry> recent(Connection connection, long userId, int limit) throws SQLException {
        if (limit <= 0) {
            return List.of();
        }
        List<ActivityEntry> entries = new ArrayList<>();
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT id, at, kind, title, detail, reference_id FROM activity
                WHERE user_id = ?
                ORDER BY at DESC, id DESC LIMIT ?""")) {
            select.setLong(1, userId);
            select.setInt(2, limit);
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    entries.add(new ActivityEntry(
                            rows.getLong("id"),
                            EpochNanos.toInstant(rows.getLong("at")),
                            ActivityKind.valueOf(rows.getString("kind")),
                            rows.getString("title"),
                            rows.getString("detail"),
                            Rows.longOrNull(rows, "reference_id")));
                }
            }
        }
        return entries;
    }

    /**
     * Removes the entries of {@code kind} that point to the record {@code referenceId}.
     *
     * @return the number of entries removed
     */
    int deleteReferring(Connection connection, long userId, ActivityKind kind, long referenceId)
            throws SQLException {
        try (PreparedStatement delete = connection.prepareStatement(
                "DELETE FROM activity WHERE user_id = ? AND kind = ? AND reference_id = ?")) {
            delete.setLong(1, userId);
            delete.setString(2, kind.name());
            delete.setLong(3, referenceId);
            return delete.executeUpdate();
        }
    }

    /**
     * Keeps the entries of {@code kind} that point to the record {@code referenceId}, without
     * the reference.
     *
     * @return the number of entries changed
     */
    int clearReference(Connection connection, long userId, ActivityKind kind, long referenceId)
            throws SQLException {
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE activity SET reference_id = NULL WHERE user_id = ? AND kind = ? AND reference_id = ?")) {
            update.setLong(1, userId);
            update.setString(2, kind.name());
            update.setLong(3, referenceId);
            return update.executeUpdate();
        }
    }

    public void deleteAll(Connection connection, long userId) throws SQLException {
        try (PreparedStatement delete = connection.prepareStatement("DELETE FROM activity WHERE user_id = ?")) {
            delete.setLong(1, userId);
            delete.executeUpdate();
        }
    }
}
