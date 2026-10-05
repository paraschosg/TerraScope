package com.terrascope.data;

import com.terrascope.model.web.WebFinding;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Passive web reviews: the origins reviewed, the counts, and each finding with a redacted excerpt.
 * Evidence is already redacted before it reaches here, so nothing stored holds a credential. Every
 * query is limited to one account. Stateless.
 */
public final class WebReviewStore {

    /** One stored finding. */
    public record StoredFinding(String severity, String confidence, String code, String name, int cweId,
                                String url, String evidence) {
    }

    /** One stored review with its findings. */
    public record Stored(long id, Instant startedAt, Instant finishedAt, String origins, boolean spider,
                         int exchanges, int findings, List<StoredFinding> findingList) {
    }

    /** Stores a review and its findings; returns the review id. */
    long insert(Connection connection, long userId, String jobId, Instant startedAt, Instant finishedAt,
                List<String> origins, boolean spider, int exchanges, List<WebFinding> findings) throws SQLException {
        long id;
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO web_reviews (user_id, job_id, started_at, finished_at, origins, spider, exchanges, findings)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS)) {
            insert.setLong(1, userId);
            insert.setString(2, jobId);
            insert.setLong(3, EpochNanos.of(startedAt));
            insert.setLong(4, EpochNanos.of(finishedAt));
            insert.setString(5, String.join(" ", origins));
            insert.setBoolean(6, spider);
            insert.setInt(7, exchanges);
            insert.setInt(8, findings.size());
            insert.executeUpdate();
            try (ResultSet keys = insert.getGeneratedKeys()) {
                keys.next();
                id = keys.getLong(1);
            }
        }
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO web_findings (review_id, user_id, severity, confidence, code, name, cwe_id, url, evidence)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""")) {
            for (WebFinding f : findings) {
                insert.setLong(1, id);
                insert.setLong(2, userId);
                insert.setString(3, f.severity().name());
                insert.setString(4, f.confidence().name());
                insert.setString(5, f.code());
                insert.setString(6, f.name());
                insert.setInt(7, f.cweId());
                insert.setString(8, f.url());
                insert.setString(9, f.evidence());
                insert.addBatch();
            }
            insert.executeBatch();
        }
        return id;
    }

    /** Reviews at or after {@code since}. */
    public long countSince(Connection connection, long userId, Instant since) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT COUNT(*) FROM web_reviews WHERE user_id = ? AND started_at >= ?")) {
            select.setLong(1, userId);
            select.setLong(2, EpochNanos.of(since));
            try (ResultSet row = select.executeQuery()) {
                return row.next() ? row.getLong(1) : 0;
            }
        }
    }

    /** Total findings across reviews at or after {@code since}. */
    public long findingsSince(Connection connection, long userId, Instant since) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT COALESCE(SUM(findings), 0) FROM web_reviews WHERE user_id = ? AND started_at >= ?""")) {
            select.setLong(1, userId);
            select.setLong(2, EpochNanos.of(since));
            try (ResultSet row = select.executeQuery()) {
                return row.next() ? row.getLong(1) : 0;
            }
        }
    }

    /** Every review with its findings, oldest first. */
    public List<Stored> all(Connection connection, long userId) throws SQLException {
        Map<Long, Stored> reviews = new LinkedHashMap<>();
        Map<Long, List<StoredFinding>> findingsByReview = new LinkedHashMap<>();
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT id, started_at, finished_at, origins, spider, exchanges, findings
                FROM web_reviews WHERE user_id = ? ORDER BY started_at, id""")) {
            select.setLong(1, userId);
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    long id = rows.getLong(1);
                    List<StoredFinding> list = new ArrayList<>();
                    findingsByReview.put(id, list);
                    reviews.put(id, new Stored(id, EpochNanos.toInstant(rows.getLong(2)),
                            EpochNanos.toInstant(rows.getLong(3)), rows.getString(4), rows.getBoolean(5),
                            rows.getInt(6), rows.getInt(7), list));
                }
            }
        }
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT review_id, severity, confidence, code, name, cwe_id, url, evidence
                FROM web_findings WHERE user_id = ? ORDER BY review_id, rowid""")) {
            select.setLong(1, userId);
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    List<StoredFinding> list = findingsByReview.get(rows.getLong(1));
                    if (list != null) {
                        list.add(new StoredFinding(rows.getString(2), rows.getString(3), rows.getString(4),
                                rows.getString(5), rows.getInt(6), rows.getString(7), rows.getString(8)));
                    }
                }
            }
        }
        return new ArrayList<>(reviews.values());
    }

    public void deleteAll(Connection connection, long userId) throws SQLException {
        try (PreparedStatement delete = connection.prepareStatement("DELETE FROM web_findings WHERE user_id = ?")) {
            delete.setLong(1, userId);
            delete.executeUpdate();
        }
        try (PreparedStatement delete = connection.prepareStatement("DELETE FROM web_reviews WHERE user_id = ?")) {
            delete.setLong(1, userId);
            delete.executeUpdate();
        }
    }
}
