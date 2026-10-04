package com.terrascope.data;

import com.terrascope.model.wifi.WifiAccessPoint;
import com.terrascope.model.wifi.WifiNetwork;
import com.terrascope.model.wifi.WifiSurvey;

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
import java.util.Optional;

/**
 * Passive Wi-Fi surveys: per radio heard only the name, the radio address, the signal, the band
 * and channel and the protection. Every query is limited to one account. Stateless.
 */
public final class WifiStore {

    /** One stored radio. */
    public record Sighting(String ssid, String bssid, int signalDbm, String band, int channel, String security) {
    }

    /** One stored survey with its radios. */
    public record Stored(long id, Instant takenAt, String adapter, int networks, List<Sighting> sightings) {
    }

    /** Stores a survey; returns its id. */
    long insert(Connection connection, long userId, WifiSurvey survey) throws SQLException {
        long id;
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO wifi_surveys (user_id, taken_at, adapter, networks) VALUES (?, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            insert.setLong(1, userId);
            insert.setLong(2, EpochNanos.of(survey.takenAt()));
            insert.setString(3, survey.adapterName());
            insert.setInt(4, survey.networks().size());
            insert.executeUpdate();
            try (ResultSet keys = insert.getGeneratedKeys()) {
                keys.next();
                id = keys.getLong(1);
            }
        }
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO wifi_sightings (survey_id, user_id, ssid, bssid, signal_dbm, band, channel, security)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")) {
            for (WifiNetwork network : survey.networks()) {
                for (WifiAccessPoint ap : network.accessPoints()) {
                    insert.setLong(1, id);
                    insert.setLong(2, userId);
                    insert.setString(3, network.hidden() ? "" : network.ssid());
                    insert.setString(4, ap.bssid());
                    insert.setInt(5, ap.signalDbm());
                    insert.setString(6, ap.band().label());
                    insert.setInt(7, ap.channel());
                    insert.setString(8, ap.security().name());
                    insert.addBatch();
                }
            }
            insert.executeBatch();
        }
        return id;
    }

    /** When the newest survey of the account was taken. */
    Optional<Instant> latest(Connection connection, long userId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT MAX(taken_at) FROM wifi_surveys WHERE user_id = ?")) {
            select.setLong(1, userId);
            try (ResultSet row = select.executeQuery()) {
                if (row.next()) {
                    long at = row.getLong(1);
                    return row.wasNull() ? Optional.empty() : Optional.of(EpochNanos.toInstant(at));
                }
                return Optional.empty();
            }
        }
    }

    /** Surveys taken at or after {@code since}. */
    public long countSince(Connection connection, long userId, Instant since) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT COUNT(*) FROM wifi_surveys WHERE user_id = ? AND taken_at >= ?")) {
            select.setLong(1, userId);
            select.setLong(2, EpochNanos.of(since));
            try (ResultSet row = select.executeQuery()) {
                return row.next() ? row.getLong(1) : 0;
            }
        }
    }

    /** Distinct networks (names, and radios of hidden ones) heard at or after {@code since}. */
    public long networksSince(Connection connection, long userId, Instant since) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT COUNT(DISTINCT CASE WHEN s.ssid = '' THEN 'hidden:' || s.bssid ELSE 'ssid:' || s.ssid END)
                FROM wifi_sightings s JOIN wifi_surveys v ON v.id = s.survey_id
                WHERE s.user_id = ? AND v.taken_at >= ?""")) {
            select.setLong(1, userId);
            select.setLong(2, EpochNanos.of(since));
            try (ResultSet row = select.executeQuery()) {
                return row.next() ? row.getLong(1) : 0;
            }
        }
    }

    /** Every survey with its radios, oldest first. */
    public List<Stored> all(Connection connection, long userId) throws SQLException {
        Map<Long, Stored> surveys = new LinkedHashMap<>();
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT id, taken_at, adapter, networks FROM wifi_surveys WHERE user_id = ? ORDER BY taken_at, id")) {
            select.setLong(1, userId);
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    surveys.put(rows.getLong(1), new Stored(rows.getLong(1), EpochNanos.toInstant(rows.getLong(2)),
                            rows.getString(3), rows.getInt(4), new ArrayList<>()));
                }
            }
        }
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT survey_id, ssid, bssid, signal_dbm, band, channel, security
                FROM wifi_sightings WHERE user_id = ? ORDER BY survey_id, rowid""")) {
            select.setLong(1, userId);
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    Stored survey = surveys.get(rows.getLong(1));
                    if (survey != null) {
                        survey.sightings().add(new Sighting(rows.getString(2), rows.getString(3), rows.getInt(4),
                                rows.getString(5), rows.getInt(6), rows.getString(7)));
                    }
                }
            }
        }
        List<Stored> out = new ArrayList<>();
        surveys.values().forEach(s -> out.add(new Stored(s.id(), s.takenAt(), s.adapter(), s.networks(),
                List.copyOf(s.sightings()))));
        return out;
    }

    public void deleteAll(Connection connection, long userId) throws SQLException {
        try (PreparedStatement delete = connection.prepareStatement("DELETE FROM wifi_sightings WHERE user_id = ?")) {
            delete.setLong(1, userId);
            delete.executeUpdate();
        }
        try (PreparedStatement delete = connection.prepareStatement("DELETE FROM wifi_surveys WHERE user_id = ?")) {
            delete.setLong(1, userId);
            delete.executeUpdate();
        }
    }
}
