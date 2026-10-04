package com.terrascope.demo;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.terrascope.core.Events.AccountUpdated;
import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.RecordsChanged;
import com.terrascope.core.Events.SettingsChanged;
import com.terrascope.core.Events.SignedIn;
import com.terrascope.core.Events.SignedOut;
import com.terrascope.model.account.PasswordStrength;
import com.terrascope.model.account.UserAccount;
import com.terrascope.model.account.UserSettings;
import com.terrascope.model.insights.Period;
import com.terrascope.service.AccountException;
import com.terrascope.service.AccountException.Kind;
import com.terrascope.service.AccountService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccountsTest {

    private final SampleFixture fixture = new SampleFixture(false);
    private final AccountService accounts = fixture.services.accounts();

    @AfterEach
    void close() {
        fixture.close();
    }

    @Test
    void theSampleUserSignsIn() throws Exception {
        assertTrue(accounts.hasAnyAccount());
        assertTrue(accounts.current().isEmpty());
        assertTrue(fixture.services.history().scans("", 10, 0).isEmpty(), "empty while nobody is signed in");
        assertEquals(UserSettings.defaults(), fixture.services.settings().current());
        char[] password = SampleServices.SAMPLE_PASSWORD.toCharArray();
        var session = accounts.signIn("ALEX", password);
        assertArrayEquals(new char[password.length], password, "password wiped");
        assertEquals("Alex Morgan", session.user().displayName());
        assertTrue(session.user().authorizedUseAcknowledged());
        assertEquals(1, fixture.events(SignedIn.class).size());
        assertFalse(fixture.services.history().scans("", 10, 0).isEmpty());
        assertEquals(fixture.services.history().scans("", 100_000, 0).size(), fixture.services.history().countScans());
        assertEquals(fixture.services.history().captures(100_000, 0).size(),
                fixture.services.history().countCaptures());
        assertEquals(fixture.services.inventory().devices("").size(), fixture.services.inventory().countDevices());
        assertTrue(fixture.services.inventory().countDevices() > 0);
        accounts.signOut();
        assertEquals(0, fixture.services.history().countScans());
        assertEquals(0, fixture.services.history().countCaptures());
        assertEquals(0, fixture.services.inventory().countDevices());
        assertEquals(1, fixture.events(SignedOut.class).size());
        assertTrue(accounts.current().isEmpty());
    }

    @Test
    void fiveWrongPasswordsLockForAShortWhile() throws Exception {
        for (int i = 0; i < 4; i++) {
            assertEquals(Kind.WRONG_CREDENTIALS, assertThrows(AccountException.class,
                    () -> accounts.signIn("alex", "not-the-password".toCharArray())).kind());
        }
        AccountException locked = assertThrows(AccountException.class,
                () -> accounts.signIn("alex", "not-the-password".toCharArray()));
        assertEquals(Kind.LOCKED_OUT, locked.kind());
        assertEquals(SampleAccounts.LOCKOUT, locked.retryAfter());
        assertEquals(Kind.LOCKED_OUT, assertThrows(AccountException.class,
                () -> accounts.signIn("alex", SampleServices.SAMPLE_PASSWORD.toCharArray())).kind(),
                "even the right password waits");
        fixture.time.advance(SampleAccounts.LOCKOUT.plusSeconds(1));
        accounts.signIn("alex", SampleServices.SAMPLE_PASSWORD.toCharArray());
        assertTrue(accounts.current().isPresent());
        assertEquals(Kind.WRONG_CREDENTIALS, assertThrows(AccountException.class,
                () -> accounts.signIn("nobody", "whatever-1234".toCharArray())).kind(), "unknown names look the same");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "short", "password123", "aaaaaaaaaaaa", "abcdefghijk", "onlyletterslong", "Correct-Horse-7",
            "correct horse battery staple", "Tr0ub4dor&3xyzzy"})
    void problemsAndStrengthAgree(String candidate) {
        char[] password = candidate.toCharArray();
        boolean acceptable = accounts.passwordProblems(password).isEmpty();
        PasswordStrength strength = accounts.passwordStrength(password);
        assertEquals(acceptable, strength.accepted(), candidate + " → " + strength);
        assertArrayEquals(candidate.toCharArray(), password, "not wiped");
    }

    @Test
    void registerAcknowledgeRenameAndChangePassword() throws Exception {
        assertEquals(Kind.INVALID_USERNAME, assertThrows(AccountException.class,
                () -> accounts.register("a b", "", "Correct-Horse-7".toCharArray())).kind());
        assertEquals(Kind.USERNAME_TAKEN, assertThrows(AccountException.class,
                () -> accounts.register("Alex", "", "Correct-Horse-7".toCharArray())).kind());
        assertEquals(Kind.WEAK_PASSWORD, assertThrows(AccountException.class,
                () -> accounts.register("sam", "", "password123".toCharArray())).kind());
        UserAccount sam = accounts.register("sam", "  ", "Correct-Horse-7".toCharArray());
        assertEquals("sam", sam.displayName());
        assertTrue(accounts.current().isEmpty(), "register does not sign in");
        accounts.signIn("sam", "Correct-Horse-7".toCharArray());
        assertFalse(accounts.current().orElseThrow().user().authorizedUseAcknowledged());
        assertTrue(fixture.services.inventory().devices("").isEmpty(), "a new account starts empty");
        accounts.acknowledgeAuthorizedUse();
        assertTrue(accounts.current().orElseThrow().user().authorizedUseAcknowledged());
        accounts.updateDisplayName("Sam Lee");
        assertEquals("Sam Lee", accounts.current().orElseThrow().user().displayName());
        assertEquals(2, fixture.events(AccountUpdated.class).size());
        assertEquals(Kind.WRONG_CREDENTIALS, assertThrows(AccountException.class,
                () -> accounts.changePassword("wrong-password".toCharArray(), "Another-Horse-8".toCharArray())).kind());
        accounts.changePassword("Correct-Horse-7".toCharArray(), "Another-Horse-8".toCharArray());
        accounts.signOut();
        accounts.signIn("sam", "Another-Horse-8".toCharArray());

        fixture.services.settings().update(UserSettings.defaults().toBuilder().recordTerminalCommands(true).build());
        assertTrue(fixture.services.settings().current().recordTerminalCommands());
        assertEquals(1, fixture.events(SettingsChanged.class).size());
    }

    @Test
    void exportWritesJsonThatParses(@TempDir Path folder) throws Exception {
        assertEquals(Kind.NOT_SIGNED_IN, assertThrows(AccountException.class, () -> accounts.exportData(folder)).kind());
        fixture.services.signInSampleUser();
        Path file = accounts.exportData(folder);
        assertTrue(Files.size(file) > 50_000);
        JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals("alex", root.getAsJsonObject("account").get("username").getAsString());
        assertEquals(fixture.services.history().scans("", 1000, 0).size(), root.getAsJsonArray("scans").size());
        assertEquals(31, root.getAsJsonArray("devices").size());
        assertEquals(9, root.getAsJsonArray("captures").size());
        assertTrue(root.get("exportedAt").getAsString().startsWith("2026-09-30T"));
        assertFalse(Files.readString(file).contains(SampleServices.SAMPLE_PASSWORD));
    }

    @Test
    void deletingRecordedDataAndTheAccount() throws Exception {
        fixture.services.signInSampleUser();
        assertEquals(Kind.WRONG_CREDENTIALS, assertThrows(AccountException.class,
                () -> accounts.deleteRecordedData("wrong".toCharArray())).kind());
        accounts.deleteRecordedData(SampleServices.SAMPLE_PASSWORD.toCharArray());
        assertTrue(fixture.events(RecordsChanged.class).stream().anyMatch(changed -> changed.kind() == RecordKind.ALL));
        assertTrue(fixture.services.history().scans("", 10, 0).isEmpty());
        assertEquals(0, fixture.services.insights().summary(Period.ALL_TIME).totals().scans());
        assertTrue(accounts.current().isPresent(), "the account stays");
        accounts.deleteAccount(SampleServices.SAMPLE_PASSWORD.toCharArray());
        assertTrue(accounts.current().isEmpty());
        assertFalse(accounts.hasAnyAccount());
        fixture.drain();
        assertEquals(Kind.WRONG_CREDENTIALS, assertThrows(AccountException.class,
                () -> accounts.signIn("alex", SampleServices.SAMPLE_PASSWORD.toCharArray())).kind());
    }

    @Test
    void theRecorderFollowsTheSettings() throws Exception {
        fixture.services.signInSampleUser();
        fixture.services.settings().update(UserSettings.defaults().toBuilder().recordScans(false).build());
        int scans = fixture.services.history().scans("", 1000, 0).size();
        var job = fixture.services.scans().start(com.terrascope.model.scan.ScanRequest.of(
                com.terrascope.model.scan.ScanProfile.byId(com.terrascope.model.scan.ScanProfile.QUICK),
                SampleNetwork.PI, com.terrascope.model.scan.ScanEngineKind.BUILT_IN,
                com.terrascope.model.scan.ScanTiming.POLITE), null);
        fixture.run(Duration.ofSeconds(13));
        assertTrue(job.state().finished());
        assertEquals(scans, fixture.services.history().scans("", 1000, 0).size(), "not kept");
    }
}
