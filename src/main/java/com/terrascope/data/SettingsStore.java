package com.terrascope.data;

import com.terrascope.model.account.UserSettings;
import com.terrascope.model.scan.ScanTiming;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

/** The {@code settings} table: one row per account. Stateless. */
public final class SettingsStore {

    /** Empty when the account does not exist (any more). */
    public Optional<UserSettings> load(Connection connection, long userId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT record_scans, record_devices, record_capture_summaries, record_usage,
                       record_terminal_commands, reduced_motion, nmap_path, default_timing,
                       max_packets_per_capture, terminal_shell, terminal_font_size, record_wifi,
                       record_web_scans
                FROM settings WHERE user_id = ?""")) {
            select.setLong(1, userId);
            try (ResultSet row = select.executeQuery()) {
                if (!row.next()) {
                    return Optional.empty();
                }
                return Optional.of(new UserSettings(
                        row.getBoolean("record_scans"),
                        row.getBoolean("record_devices"),
                        row.getBoolean("record_capture_summaries"),
                        row.getBoolean("record_usage"),
                        row.getBoolean("record_terminal_commands"),
                        row.getBoolean("reduced_motion"),
                        row.getString("nmap_path"),
                        timing(row.getString("default_timing")),
                        row.getInt("max_packets_per_capture"),
                        row.getString("terminal_shell"),
                        row.getInt("terminal_font_size"),
                        row.getBoolean("record_wifi"),
                        row.getBoolean("record_web_scans")));
            }
        }
    }

    public void save(Connection connection, long userId, UserSettings settings) throws SQLException {
        try (PreparedStatement upsert = connection.prepareStatement("""
                INSERT INTO settings (user_id, record_scans, record_devices, record_capture_summaries,
                                      record_usage, record_terminal_commands, reduced_motion, nmap_path,
                                      default_timing, max_packets_per_capture, terminal_shell,
                                      terminal_font_size, record_wifi, record_web_scans)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id) DO UPDATE SET
                    record_scans = excluded.record_scans,
                    record_devices = excluded.record_devices,
                    record_capture_summaries = excluded.record_capture_summaries,
                    record_usage = excluded.record_usage,
                    record_terminal_commands = excluded.record_terminal_commands,
                    reduced_motion = excluded.reduced_motion,
                    nmap_path = excluded.nmap_path,
                    default_timing = excluded.default_timing,
                    max_packets_per_capture = excluded.max_packets_per_capture,
                    terminal_shell = excluded.terminal_shell,
                    terminal_font_size = excluded.terminal_font_size,
                    record_wifi = excluded.record_wifi,
                    record_web_scans = excluded.record_web_scans""")) {
            upsert.setLong(1, userId);
            upsert.setBoolean(2, settings.recordScans());
            upsert.setBoolean(3, settings.recordDevices());
            upsert.setBoolean(4, settings.recordCaptureSummaries());
            upsert.setBoolean(5, settings.recordUsage());
            upsert.setBoolean(6, settings.recordTerminalCommands());
            upsert.setBoolean(7, settings.reducedMotion());
            upsert.setString(8, settings.nmapPath());
            upsert.setString(9, settings.defaultTiming().name());
            upsert.setInt(10, settings.maxPacketsPerCapture());
            upsert.setString(11, settings.terminalShell());
            upsert.setInt(12, settings.terminalFontSize());
            upsert.setBoolean(13, settings.recordWifi());
            upsert.setBoolean(14, settings.recordWebScans());
            upsert.executeUpdate();
        }
    }

    /** A timing this version does not know falls back to the default, as a missing one does. */
    private static ScanTiming timing(String name) {
        try {
            return ScanTiming.valueOf(name);
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }
}
