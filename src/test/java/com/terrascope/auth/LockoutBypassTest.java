package com.terrascope.auth;

import com.terrascope.data.TestModule;
import com.terrascope.service.AccountException;
import com.terrascope.service.AccountException.Kind;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ways to get around a lock-out that must not work. */
class LockoutBypassTest {

    @TempDir
    Path home;

    private TestModule data;

    @BeforeEach
    void open() throws Exception {
        data = TestModule.open(home);
        data.register("Alex");
    }

    @AfterEach
    void close() {
        data.close();
    }

    private AccountException signIn(String username, String password) {
        return assertThrows(AccountException.class, () -> data.accounts().signIn(username, password.toCharArray()));
    }

    @Test
    void failuresCountForTheAccountWhateverTheCaseOfTheUserName() {
        for (String typed : List.of("alex", "ALEX", " Alex ", "aLeX")) {
            assertEquals(Kind.WRONG_CREDENTIALS, signIn(typed, "not the password").kind());
        }

        assertEquals(Kind.LOCKED_OUT, signIn("AlEx", "not the password").kind());
        AccountException locked = signIn("alex", TestModule.PASSWORD);
        assertEquals(Kind.LOCKED_OUT, locked.kind());
        assertTrue(locked.retryAfter().compareTo(Duration.ofMinutes(5)) <= 0, locked.retryAfter().toString());
    }

    @Test
    void aRestartDoesNotLiftTheLock() throws Exception {
        for (int i = 0; i < 5; i++) {
            signIn("alex", "not the password");
        }
        data.close();
        data = TestModule.open(home, data.clock());

        assertEquals(Kind.LOCKED_OUT, signIn("ALEX", TestModule.PASSWORD).kind());
        data.clock().advance(Duration.ofMinutes(5));
        assertEquals("Alex", data.accounts().signIn("alex", TestModule.password()).user().username());
    }

    @Test
    void aUserNameWithOtherWhiteSpaceIsNotTheAccount() {
        for (int i = 0; i < 6; i++) {
            assertEquals(Kind.WRONG_CREDENTIALS, signIn("alex\t", "not the password").kind());
        }

        assertEquals(0, data.number("SELECT failed_attempts FROM users"));
    }
}
