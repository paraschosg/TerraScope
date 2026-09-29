package com.terrascope.data;

import com.terrascope.model.account.UserAccount;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;

/** The {@code users} table. Stateless; every method works on the connection it is given. */
public final class UserStore {

    /**
     * An account as stored, with what sign-in needs.
     *
     * @param passwordHash   Argon2id in PHC form
     * @param failedAttempts wrong passwords since the last success or lock-out
     * @param lockouts       lock-outs since the last success
     * @param lockedUntil    end of the current or last lock-out, or null
     */
    public record StoredUser(
            UserAccount account,
            String passwordHash,
            int failedAttempts,
            int lockouts,
            Instant lockedUntil) {

        /** Leaves the hash out, so that it cannot end up in a log. */
        @Override
        public String toString() {
            return "StoredUser[" + account.username() + "]";
        }
    }

    private static final String COLUMNS = """
            id, username, display_name, password_hash, created_at, last_sign_in_at,
            authorized_use_acknowledged, failed_attempts, lockouts, locked_until""";

    /** What makes user names unique ignoring case. */
    public static String keyOf(String username) {
        return username.toLowerCase(Locale.ROOT);
    }

    public boolean any(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet row = statement.executeQuery("SELECT EXISTS (SELECT 1 FROM users)")) {
            return row.next() && row.getBoolean(1);
        }
    }

    public Optional<StoredUser> byUsername(Connection connection, String username) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT " + COLUMNS + " FROM users WHERE username_key = ?")) {
            select.setString(1, keyOf(username));
            return first(select);
        }
    }

    public Optional<StoredUser> byId(Connection connection, long userId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT " + COLUMNS + " FROM users WHERE id = ?")) {
            select.setLong(1, userId);
            return first(select);
        }
    }

    /** The caller has made sure that the user name is free. */
    public UserAccount insert(Connection connection, String username, String displayName, String passwordHash,
                              Instant createdAt) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO users (username, username_key, display_name, password_hash, created_at)
                VALUES (?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS)) {
            insert.setString(1, username);
            insert.setString(2, keyOf(username));
            insert.setString(3, displayName);
            insert.setString(4, passwordHash);
            insert.setLong(5, EpochNanos.of(createdAt));
            insert.executeUpdate();
            try (ResultSet keys = insert.getGeneratedKeys()) {
                keys.next();
                return new UserAccount(keys.getLong(1), username, displayName, createdAt, null, false);
            }
        }
    }

    /** A successful sign-in: forgets earlier failures and lock-outs. */
    public void recordSignIn(Connection connection, long userId, Instant at) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement("""
                UPDATE users SET last_sign_in_at = ?, failed_attempts = 0, lockouts = 0, locked_until = NULL
                WHERE id = ?""")) {
            update.setLong(1, EpochNanos.of(at));
            update.setLong(2, userId);
            update.executeUpdate();
        }
    }

    /** The password was right where no sign-in happens: forgets earlier failures and lock-outs. */
    public void clearFailures(Connection connection, long userId) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE users SET failed_attempts = 0, lockouts = 0, locked_until = NULL WHERE id = ?")) {
            update.setLong(1, userId);
            update.executeUpdate();
        }
    }

    public void storeFailures(Connection connection, long userId, int failedAttempts, int lockouts,
                              Instant lockedUntil) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE users SET failed_attempts = ?, lockouts = ?, locked_until = ? WHERE id = ?")) {
            update.setInt(1, failedAttempts);
            update.setInt(2, lockouts);
            update.setObject(3, EpochNanos.ofNullable(lockedUntil));
            update.setLong(4, userId);
            update.executeUpdate();
        }
    }

    public void acknowledgeAuthorizedUse(Connection connection, long userId) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE users SET authorized_use_acknowledged = 1 WHERE id = ?")) {
            update.setLong(1, userId);
            update.executeUpdate();
        }
    }

    public void rename(Connection connection, long userId, String displayName) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE users SET display_name = ? WHERE id = ?")) {
            update.setString(1, displayName);
            update.setLong(2, userId);
            update.executeUpdate();
        }
    }

    public void storePasswordHash(Connection connection, long userId, String passwordHash) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE users SET password_hash = ? WHERE id = ?")) {
            update.setString(1, passwordHash);
            update.setLong(2, userId);
            update.executeUpdate();
        }
    }

    /** Removes the account; everything recorded for it goes with it. */
    public boolean delete(Connection connection, long userId) throws SQLException {
        try (PreparedStatement delete = connection.prepareStatement("DELETE FROM users WHERE id = ?")) {
            delete.setLong(1, userId);
            return delete.executeUpdate() > 0;
        }
    }

    private static Optional<StoredUser> first(PreparedStatement select) throws SQLException {
        try (ResultSet row = select.executeQuery()) {
            return row.next() ? Optional.of(map(row)) : Optional.empty();
        }
    }

    private static StoredUser map(ResultSet row) throws SQLException {
        UserAccount account = new UserAccount(
                row.getLong("id"),
                row.getString("username"),
                row.getString("display_name"),
                EpochNanos.toInstant(row.getLong("created_at")),
                Rows.instantOrNull(row, "last_sign_in_at"),
                row.getBoolean("authorized_use_acknowledged"));
        return new StoredUser(
                account,
                row.getString("password_hash"),
                row.getInt("failed_attempts"),
                row.getInt("lockouts"),
                Rows.instantOrNull(row, "locked_until"));
    }
}
