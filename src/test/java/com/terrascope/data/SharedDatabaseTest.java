package com.terrascope.data;

import com.terrascope.service.AccountException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Clock;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A database that another copy of the app uses too, holds locked, or cannot read. */
class SharedDatabaseTest {

    @TempDir
    Path home;

    @Test
    void twoCopiesOfTheAppShareTheDatabase() throws Exception {
        try (TestModule first = TestModule.open(home); TestModule second = TestModule.open(home)) {
            first.registerAndSignIn("alex");
            first.scanned(Samples.completed("job-1", Samples.quickScanOf("10.0.0.0/24"), first.clock().instant(),
                    Samples.host("10.0.0.1")));

            second.signIn("alex");

            assertEquals(1, second.history().scans("", 10, 0).size());
            assertEquals(AccountException.Kind.USERNAME_TAKEN,
                    assertThrows(AccountException.class, () -> second.register("ALEX")).kind());
        }
    }

    @Test
    void aDatabaseLockedByAnotherProgramFailsReadablyAndWorksAgainWhenReleased() throws Exception {
        try (TestModule data = TestModule.open(home)) {
            data.register("alex");
            String url = "jdbc:sqlite:" + home.resolve("terrascope.db").toString().replace('\\', '/');
            try (Connection other = DriverManager.getConnection(url); Statement statement = other.createStatement()) {
                statement.execute("BEGIN EXCLUSIVE");

                AccountException refused = assertThrows(AccountException.class, () -> data.register("kim"));
                assertEquals(AccountException.Kind.STORAGE, refused.kind());
                assertTrue(refused.getMessage().contains("could not read or save"), refused.getMessage());
                StorageException notOpened = assertThrows(StorageException.class,
                        () -> Database.open(home.resolve("terrascope.db"), Clock.systemUTC()));
                assertTrue(notOpened.getMessage().startsWith("Cannot open the database"), notOpened.getMessage());
                assertTrue(notOpened.getMessage().contains("locked"), notOpened.getMessage());

                statement.execute("ROLLBACK");
            }
            data.register("kim");
            assertEquals(2, data.number("SELECT COUNT(*) FROM users"));
        }
    }

    @Test
    void aFileThatIsNotADatabaseIsLeftAsItWas() throws Exception {
        Path file = home.resolve("terrascope.db");
        byte[] content = "SQLite format 3\u0000 but then nothing that makes sense ".repeat(200)
                .getBytes(StandardCharsets.ISO_8859_1);
        Files.write(file, content);

        StorageException refused = assertThrows(StorageException.class,
                () -> Database.open(file, Clock.systemUTC()));

        assertTrue(refused.getMessage().startsWith("Cannot open the database " + file), refused.getMessage());
        assertArrayEquals(content, Files.readAllBytes(file));
    }

    @Test
    void aDatabaseOfANewerVersionKeepsItsData() throws Exception {
        try (TestModule data = TestModule.open(home)) {
            data.register("alex");
        }
        String url = "jdbc:sqlite:" + home.resolve("terrascope.db").toString().replace('\\', '/');
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO schema_version (version, script, applied_at) VALUES (99, 'x', 0)");
        }

        StorageException refused = assertThrows(StorageException.class, () -> TestModule.open(home));

        assertTrue(refused.getMessage().contains("newer version of TerraScope"), refused.getMessage());
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT username FROM users")) {
            assertTrue(rows.next());
            assertEquals("alex", rows.getString(1));
        }
        assertTrue(Arrays.stream(home.toFile().list()).anyMatch(name -> name.equals("terrascope.db")));
    }
}
