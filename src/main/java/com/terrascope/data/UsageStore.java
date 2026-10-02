package com.terrascope.data;

import com.terrascope.model.insights.ToolUsage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Which screen was shown, when and for how long. Every query is limited to one account. Stateless. */
public final class UsageStore {

    /** One showing of a screen. */
    public record Shown(String viewId, Instant shownAt, Duration shownFor) {
    }

    void append(Connection connection, long userId, String viewId, Instant shownAt, Duration shownFor)
            throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO view_usage (user_id, view_id, shown_at, shown_for) VALUES (?, ?, ?, ?)")) {
            insert.setLong(1, userId);
            insert.setString(2, viewId);
            insert.setLong(3, EpochNanos.of(shownAt));
            insert.setLong(4, shownFor.toNanos());
            insert.executeUpdate();
        }
    }

    /** Use of each screen that was shown at or after {@code since}; the most used screen first. */
    public List<ToolUsage> since(Connection connection, long userId, Instant since) throws SQLException {
        List<ToolUsage> usage = new ArrayList<>();
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT view_id, SUM(shown_for) AS total, COUNT(*) AS opened
                FROM view_usage WHERE user_id = ? AND shown_at >= ?
                GROUP BY view_id
                ORDER BY total DESC, opened DESC, view_id""")) {
            select.setLong(1, userId);
            select.setLong(2, EpochNanos.of(since));
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    usage.add(new ToolUsage(rows.getString("view_id"), Duration.ofNanos(rows.getLong("total")),
                            rows.getInt("opened")));
                }
            }
        }
        return usage;
    }

    /** Every showing of a screen, oldest first. */
    public List<Shown> all(Connection connection, long userId) throws SQLException {
        List<Shown> shown = new ArrayList<>();
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT view_id, shown_at, shown_for FROM view_usage WHERE user_id = ? ORDER BY shown_at, id")) {
            select.setLong(1, userId);
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    shown.add(new Shown(rows.getString(1), EpochNanos.toInstant(rows.getLong(2)),
                            Duration.ofNanos(rows.getLong(3))));
                }
            }
        }
        return shown;
    }

    public void deleteAll(Connection connection, long userId) throws SQLException {
        try (PreparedStatement delete = connection.prepareStatement("DELETE FROM view_usage WHERE user_id = ?")) {
            delete.setLong(1, userId);
            delete.executeUpdate();
        }
    }
}
