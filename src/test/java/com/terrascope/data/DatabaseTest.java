package com.terrascope.data;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-09-29T08:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path directory;

    @Test
    void opensWithWriteAheadLogForeignKeysAndBusyTimeout() {
        try (Database database = Database.open(directory.resolve("terrascope.db"), CLOCK)) {
            assertEquals("wal", database.write(connection -> pragma(connection, "journal_mode")));
            assertEquals("1", database.write(connection -> pragma(connection, "foreign_keys")));
            assertEquals("5000", database.write(connection -> pragma(connection, "busy_timeout")));
            assertEquals("1", database.write(connection -> pragma(connection, "secure_delete")));
            assertEquals("5000", database.read(connection -> pragma(connection, "busy_timeout")));
        }
    }

    @Test
    void migrationsRunOnceAndReopeningChangesNothing() {
        Path file = directory.resolve("terrascope.db");
        List<String> first;
        try (Database database = Database.open(file, CLOCK)) {
            first = database.read(DatabaseTest::appliedMigrations);
            database.write(connection -> insertUser(connection, "kept"));
        }
        try (Database database = Database.open(file, CLOCK)) {
            assertEquals(first, database.read(DatabaseTest::appliedMigrations));
            assertEquals(1, rows(database, "users"));
        }
        assertEquals(Migrations.latestVersion(), first.size());
        assertTrue(first.getFirst().startsWith("1 V001__"), first.toString());
    }

    @Test
    void refusesADatabaseWrittenByANewerVersion() {
        Path file = directory.resolve("terrascope.db");
        try (Database database = Database.open(file, CLOCK)) {
            database.write(connection -> {
                try (Statement statement = connection.createStatement()) {
                    return statement.executeUpdate(
                            "INSERT INTO schema_version (version, script, applied_at) VALUES (999, 'future', 0)");
                }
            });
        }
        StorageException refused = assertThrows(StorageException.class, () -> Database.open(file, CLOCK));
        assertTrue(refused.getMessage().contains("newer version"), refused.getMessage());
    }

    @Test
    void failsClearlyWhenTheFileIsNotADatabase() throws Exception {
        Path file = directory.resolve("terrascope.db");
        Files.writeString(file, "this is not a database, it is a text file that is long enough to be read");
        assertThrows(StorageException.class, () -> Database.open(file, CLOCK));
    }

    @Test
    void aFailedWriteIsRolledBackAndLaterWritesStillWork() {
        try (Database database = Database.open(directory.resolve("terrascope.db"), CLOCK)) {
            assertThrows(StorageException.class, () -> database.write(connection -> {
                insertUser(connection, "lost");
                throw new SQLException("simulated failure");
            }));
            assertThrows(IllegalArgumentException.class, () -> database.write(connection -> {
                insertUser(connection, "lost-too");
                throw new IllegalArgumentException("simulated bug");
            }));
            database.write(connection -> insertUser(connection, "stored"));
            assertEquals(1, rows(database, "users"));
        }
    }

    @Test
    void readersCannotWrite() {
        try (Database database = Database.open(directory.resolve("terrascope.db"), CLOCK)) {
            assertThrows(StorageException.class, () -> database.read(connection -> insertUser(connection, "sneaky")));
            assertEquals(0, rows(database, "users"));
        }
    }

    @Test
    void queuedWritesRunInOrderAndCloseWritesWhatIsQueued() {
        Path file = directory.resolve("terrascope.db");
        List<CompletableFuture<Integer>> queued = new ArrayList<>();
        try (Database database = Database.open(file, CLOCK)) {
            for (int i = 0; i < 50; i++) {
                String name = "user-" + i;
                queued.add(database.writeLater(connection -> insertUser(connection, name)));
            }
        }
        queued.forEach(CompletableFuture::join);
        try (Database database = Database.open(file, CLOCK)) {
            List<String> names = database.read(connection -> {
                List<String> found = new ArrayList<>();
                try (Statement statement = connection.createStatement();
                     ResultSet rows = statement.executeQuery("SELECT username FROM users ORDER BY id")) {
                    while (rows.next()) {
                        found.add(rows.getString(1));
                    }
                }
                return found;
            });
            assertEquals(50, names.size());
            assertEquals("user-0", names.getFirst());
            assertEquals("user-49", names.getLast());
        }
    }

    @Test
    void closingTwiceIsHarmlessAndAClosedDatabaseSaysSo() {
        Database database = Database.open(directory.resolve("terrascope.db"), CLOCK);
        database.close();
        database.close();
        assertThrows(StorageException.class, () -> database.read(connection -> count(connection, "users")));
        assertThrows(StorageException.class, () -> database.write(connection -> insertUser(connection, "late")));
        CompletionException late = assertThrows(CompletionException.class,
                () -> database.writeLater(connection -> insertUser(connection, "later")).join());
        assertInstanceOf(StorageException.class, late.getCause());
    }

    @Test
    void deletingAUserRemovesTheRowsThatBelongToIt() {
        try (Database database = Database.open(directory.resolve("terrascope.db"), CLOCK)) {
            database.write(connection -> insertUser(connection, "owner"));
            database.write(connection -> {
                try (Statement statement = connection.createStatement()) {
                    statement.executeUpdate("""
                            INSERT INTO activity (user_id, at, kind, title, detail)
                            SELECT id, 0, 'NOTICE', 'a title', '' FROM users""");
                    return statement.executeUpdate("DELETE FROM users");
                }
            });
            assertEquals(0, rows(database, "activity"));
        }
    }

    private static String pragma(Connection connection, String name) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet row = statement.executeQuery("PRAGMA " + name)) {
            return row.next() ? row.getString(1) : null;
        }
    }

    private static List<String> appliedMigrations(Connection connection) throws SQLException {
        List<String> applied = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT version, script FROM schema_version ORDER BY version")) {
            while (rows.next()) {
                applied.add(rows.getInt(1) + " " + rows.getString(2));
            }
        }
        return applied;
    }

    private static int insertUser(Connection connection, String username) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO users (username, username_key, display_name, password_hash, created_at)
                VALUES (?, ?, ?, 'not a hash', 0)""")) {
            insert.setString(1, username);
            insert.setString(2, username);
            insert.setString(3, username);
            return insert.executeUpdate();
        }
    }

    private static int rows(Database database, String table) {
        return database.read(connection -> count(connection, table));
    }

    private static int count(Connection connection, String table) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet row = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            return row.next() ? row.getInt(1) : 0;
        }
    }
}
