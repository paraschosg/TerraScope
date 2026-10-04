package com.terrascope.data;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Set;

/** Reads columns that may be empty, and counts an account's rows. */
final class Rows {

    /** The tables {@link #countOf} may count; the name goes into SQL, so only these. */
    private static final Set<String> COUNTED = Set.of("scans", "captures", "devices");

    private Rows() {
    }

    static Instant instantOrNull(ResultSet row, String column) throws SQLException {
        long nanos = row.getLong(column);
        return row.wasNull() ? null : EpochNanos.toInstant(nanos);
    }

    static Long longOrNull(ResultSet row, String column) throws SQLException {
        long value = row.getLong(column);
        return row.wasNull() ? null : value;
    }

    static Integer intOrNull(ResultSet row, String column) throws SQLException {
        int value = row.getInt(column);
        return row.wasNull() ? null : value;
    }

    /** How many rows of {@code table} belong to the account. */
    static long countOf(Connection connection, String table, long userId) throws SQLException {
        if (!COUNTED.contains(table)) {
            throw new IllegalArgumentException("not a counted table: " + table);
        }
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT COUNT(*) FROM " + table + " WHERE user_id = ?")) {
            select.setLong(1, userId);
            try (ResultSet row = select.executeQuery()) {
                return row.next() ? row.getLong(1) : 0;
            }
        }
    }
}
