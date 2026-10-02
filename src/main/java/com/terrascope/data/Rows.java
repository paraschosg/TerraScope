package com.terrascope.data;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;

/** Reads columns that may be empty. */
final class Rows {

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
}
