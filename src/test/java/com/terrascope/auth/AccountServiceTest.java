package com.terrascope.auth;

import com.terrascope.core.Events.AccountUpdated;
import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.SignedIn;
import com.terrascope.core.Events.SignedOut;
import com.terrascope.data.MutableClock;
import com.terrascope.data.Samples;
import com.terrascope.data.TestModule;
import com.terrascope.model.account.PasswordStrength;
import com.terrascope.model.account.Session;
import com.terrascope.model.account.UserAccount;
import com.terrascope.core.Events.ScanFinished;
import com.terrascope.core.Events.ScanStarted;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.service.AccountException;
import com.terrascope.service.AccountException.Kind;
import com.terrascope.service.AccountService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccountServiceTest {

    @TempDir
    Path home;

    private TestModule data;
    private AccountService accounts;
    private MutableClock clock;

    @BeforeEach
    void open() {
        data = TestModule.open(home);
        accounts = data.accounts();
        clock = data.clock();
    }

    @AfterEach
    void close() {
        data.close();
    }

    private static AccountException refused(Kind kind, Executable attempt) {
        AccountException refusal = assertThrows(AccountException.class, attempt);
        assertEquals(kind, refusal.kind(), refusal.getMessage());
        assertFalse(refusal.getMessage().isBlank());
        assertFalse(refusal.advice().isBlank());
        return refusal;
    }

    private void failToSignIn(String username, int times) {
        for (int i = 0; i < times; i++) {
            refused(Kind.WRONG_CREDENTIALS, () -> accounts.signIn(username, "not the password".toCharArray()));
        }
    }

    // Registering ------------------------------------------------------------------------------

    @Test
    void aFreshInstallationHasNoAccount() throws Exception {
        assertFalse(accounts.hasAnyAccount());
        data.register("alex");
        assertTrue(accounts.hasAnyAccount());
    }

    @Test
    void registeringCreatesTheAccountWithoutSigningIn() throws Exception {
        UserAccount account = accounts.register("Alex.Miller", "  Alex  ", TestModule.password());

        assertTrue(account.id() > 0);
        assertEquals("Alex.Miller", account.username());
        assertEquals("Alex", account.displayName());
        assertEquals(TestModule.START, account.createdAt());
        assertNull(account.lastSignInAt());
        assertFalse(account.authorizedUseAcknowledged());
        assertTrue(accounts.current().isEmpty());
        data.settle();
        assertEquals(List.of(), data.seen(SignedIn.class));
    }

    @Test
    void aBlankDisplayNameFallsBackToTheUserName() throws Exception {
        assertEquals("alex", accounts.register("alex", "   ", TestModule.password()).displayName());
        assertEquals("kim", accounts.register("kim", null, TestModule.password()).displayName());
    }

    @Test
    void aLongDisplayNameIsCut() throws Exception {
        UserAccount account = accounts.register("alex", "A".repeat(200) + "\tB", TestModule.password());
        assertEquals("A".repeat(64), account.displayName());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ALEX", "alex", "Alex", " aLeX "})
    void userNamesAreUniqueIgnoringCase(String second) throws Exception {
        data.register("Alex");

        AccountException refusal = refused(Kind.USERNAME_TAKEN,
                () -> accounts.register(second, "", TestModule.password()));
        assertTrue(refusal.getMessage().contains(second.strip()), refusal.getMessage());
        assertEquals(1, data.number("SELECT COUNT(*) FROM users"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "ab", "a b c", "alex!", "alex@home", "jörg", "../alex", "alex\n",
            "a234567890123456789012345678901234"})
    void userNamesOutsideTheRulesAreRefused(String username) {
        refused(Kind.INVALID_USERNAME, () -> accounts.register(username, "", TestModule.password()));
        assertFalse(accounts.hasAnyAccount());
    }

    @Test
    void aMissingUserNameIsRefused() {
        refused(Kind.INVALID_USERNAME, () -> accounts.register(null, "", TestModule.password()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "a.b", "A-1_b", "a23456789012345678901234567890ab"})
    void userNamesInsideTheRulesAreAccepted(String username) throws Exception {
        assertEquals(username, accounts.register(username, "", TestModule.password()).username());
    }

    @ParameterizedTest
    @ValueSource(strings = {"short", "password123", "aaaaaaaaaaaa", "sunflowerbed", "alexander.miller"})
    void weakPasswordsAreRefusedWithTheirProblems(String password) {
        AccountException refusal = refused(Kind.WEAK_PASSWORD,
                () -> accounts.register("alexander.miller", "", password.toCharArray()));

        assertEquals(String.join(" ", new PasswordPolicy().judge(password.toCharArray(), "alexander.miller")
                .problems()), refusal.advice());
        assertFalse(accounts.hasAnyAccount());
    }

    @Test
    void aMissingPasswordIsWeak() {
        refused(Kind.WEAK_PASSWORD, () -> accounts.register("alex", "", null));
    }

    @Test
    void theMeterAndTheProblemsAgree() throws Exception {
        for (String candidate : List.of("", "short", "password123", "sunflowerbed", "sunflower7bed",
                "correct horse 42", "alexander.miller")) {
            assertEquals(accounts.passwordStrength(candidate.toCharArray()).accepted(),
                    accounts.passwordProblems(candidate.toCharArray()).isEmpty(), candidate);
        }
        assertEquals(PasswordStrength.TOO_SHORT, accounts.passwordStrength(null));
        assertEquals(PasswordStrength.FAIR, accounts.passwordStrength("alexander.miller".toCharArray()));

        data.registerAndSignIn("alexander.miller");

        assertEquals(PasswordStrength.WEAK, accounts.passwordStrength("alexander.miller".toCharArray()));
        assertEquals(List.of("Do not use your user name as the password."),
                accounts.passwordProblems("Alexander.Miller".toCharArray()));
    }

    @Test
    void theMeterDoesNotWipeTheCandidate() {
        char[] candidate = TestModule.password();
        accounts.passwordProblems(candidate);
        accounts.passwordStrength(candidate);
        assertArrayEquals(TestModule.password(), candidate);
    }

    // Signing in -------------------------------------------------------------------------------

    @Test
    void signingInStartsTheSessionAndAnnouncesIt() throws Exception {
        UserAccount registered = data.register("Alex");
        clock.advance(Duration.ofMinutes(3));

        Session session = accounts.signIn("alex", TestModule.password());

        assertEquals(registered.id(), session.user().id());
        assertEquals("Alex", session.user().username());
        assertEquals(clock.instant(), session.startedAt());
        assertEquals(clock.instant(), session.user().lastSignInAt());
        assertEquals(session, accounts.current().orElseThrow());
        data.settle();
        assertEquals(List.of(new SignedIn(session)), data.seen(SignedIn.class));
    }

    @Test
    void theLastSignInIsRemembered() throws Exception {
        data.registerAndSignIn("alex");
        accounts.signOut();
        clock.advance(Duration.ofDays(1));

        assertEquals(clock.instant(), data.signIn("alex").user().lastSignInAt());
    }

    @Test
    void signingOutEndsTheSessionAndAnnouncesIt() throws Exception {
        Session session = data.registerAndSignIn("alex");

        accounts.signOut();
        accounts.signOut();

        assertTrue(accounts.current().isEmpty());
        data.settle();
        assertEquals(List.of(new SignedOut(session.user())), data.seen(SignedOut.class));
    }

    @Test
    void signingInAsSomebodyElseEndsTheRunningSession() throws Exception {
        Session alex = data.registerAndSignIn("alex");
        data.register("kim");

        Session kim = data.signIn("kim");

        assertEquals(kim, accounts.current().orElseThrow());
        data.settle();
        assertEquals(List.of(new SignedIn(alex), new SignedOut(alex.user()), new SignedIn(kim)),
                data.seen().stream().filter(event -> event instanceof SignedIn || event instanceof SignedOut)
                        .toList());
    }

    @Test
    void aWrongPasswordAndAnUnknownUserNameGetTheSameAnswer() throws Exception {
        data.register("alex");

        AccountException wrongPassword = refused(Kind.WRONG_CREDENTIALS,
                () -> accounts.signIn("alex", "not the password".toCharArray()));
        AccountException unknownUser = refused(Kind.WRONG_CREDENTIALS,
                () -> accounts.signIn("nobody", TestModule.password()));
        AccountException noUser = refused(Kind.WRONG_CREDENTIALS,
                () -> accounts.signIn(null, TestModule.password()));

        assertEquals(wrongPassword.getMessage(), unknownUser.getMessage());
        assertEquals(wrongPassword.advice(), unknownUser.advice());
        assertEquals(wrongPassword.getMessage(), noUser.getMessage());
        assertNull(wrongPassword.retryAfter());
        assertTrue(accounts.current().isEmpty());
    }

    @Test
    void aMissingPasswordIsAWrongPassword() throws Exception {
        data.register("alex");
        refused(Kind.WRONG_CREDENTIALS, () -> accounts.signIn("alex", null));
    }

    @Test
    void anUnknownUserNameCostsAHashLikeAWrongPassword() {
        PasswordHasher.Cost noticeable = new PasswordHasher.Cost(16_384, 2, 1);
        PasswordHasher hasher = new PasswordHasher(noticeable, new java.security.SecureRandom());
        String stored = hasher.hash(TestModule.password());
        long check = fastestOf(5, () -> hasher.matches("not the password".toCharArray(), stored));
        long decoy = fastestOf(5, () -> hasher.decoy("not the password".toCharArray()));

        assertTrue(decoy > check / 2 && decoy < check * 2,
                "a check took " + check + " ns, the decoy " + decoy + " ns");
    }

    private static long fastestOf(int runs, Runnable work) {
        long fastest = Long.MAX_VALUE;
        for (int i = 0; i < runs; i++) {
            long start = System.nanoTime();
            work.run();
            fastest = Math.min(fastest, System.nanoTime() - start);
        }
        return fastest;
    }

    @Test
    void passwordsAreWipedWhateverTheOutcome() throws Exception {
        char[] registered = TestModule.password();
        accounts.register("alex", "", registered);
        assertArrayEquals(new char[registered.length], registered);

        char[] taken = TestModule.password();
        refused(Kind.USERNAME_TAKEN, () -> accounts.register("alex", "", taken));
        assertArrayEquals(new char[taken.length], taken);

        char[] invalid = TestModule.password();
        refused(Kind.INVALID_USERNAME, () -> accounts.register("x", "", invalid));
        assertArrayEquals(new char[invalid.length], invalid);

        char[] weak = "short".toCharArray();
        refused(Kind.WEAK_PASSWORD, () -> accounts.register("kim", "", weak));
        assertArrayEquals(new char[weak.length], weak);

        char[] wrong = "not the password".toCharArray();
        refused(Kind.WRONG_CREDENTIALS, () -> accounts.signIn("alex", wrong));
        assertArrayEquals(new char[wrong.length], wrong);

        char[] unknown = TestModule.password();
        refused(Kind.WRONG_CREDENTIALS, () -> accounts.signIn("nobody", unknown));
        assertArrayEquals(new char[unknown.length], unknown);

        char[] right = TestModule.password();
        accounts.signIn("alex", right);
        assertArrayEquals(new char[right.length], right);

        char[] old = "not the password".toCharArray();
        char[] next = "a new passphrase 7".toCharArray();
        refused(Kind.WRONG_CREDENTIALS, () -> accounts.changePassword(old, next));
        assertArrayEquals(new char[old.length], old);
        assertArrayEquals(new char[next.length], next);

        char[] forData = "not the password".toCharArray();
        refused(Kind.WRONG_CREDENTIALS, () -> accounts.deleteRecordedData(forData));
        assertArrayEquals(new char[forData.length], forData);

        char[] forAccount = TestModule.password();
        accounts.deleteAccount(forAccount);
        assertArrayEquals(new char[forAccount.length], forAccount);
    }

    // Lock-out ---------------------------------------------------------------------------------

    @Test
    void fiveWrongPasswordsLockTheAccountForFiveMinutes() throws Exception {
        data.register("alex");
        failToSignIn("alex", 4);

        AccountException locked = refused(Kind.LOCKED_OUT,
                () -> accounts.signIn("alex", "not the password".toCharArray()));
        assertEquals(Duration.ofMinutes(5), locked.retryAfter());
        assertTrue(locked.advice().contains("5 min 0 s"), locked.advice());

        clock.advance(Duration.ofSeconds(48));
        AccountException stillLocked = refused(Kind.LOCKED_OUT, () -> data.signIn("alex"));
        assertEquals(Duration.ofSeconds(252), stillLocked.retryAfter());
        assertTrue(stillLocked.advice().contains("4 min 12 s"), stillLocked.advice());
        assertTrue(accounts.current().isEmpty());
    }

    @Test
    void theLockEndsByItself() throws Exception {
        data.register("alex");
        failToSignIn("alex", 4);
        refused(Kind.LOCKED_OUT, () -> accounts.signIn("alex", "not the password".toCharArray()));

        clock.advance(Duration.ofMinutes(5).minusMillis(1));
        refused(Kind.LOCKED_OUT, () -> data.signIn("alex"));

        clock.advance(Duration.ofMillis(1));
        assertEquals("alex", data.signIn("alex").user().username());
    }

    @Test
    void attemptsWhileLockedDoNotCount() throws Exception {
        data.register("alex");
        failToSignIn("alex", 4);
        refused(Kind.LOCKED_OUT, () -> accounts.signIn("alex", "not the password".toCharArray()));
        for (int i = 0; i < 20; i++) {
            refused(Kind.LOCKED_OUT, () -> accounts.signIn("alex", "not the password".toCharArray()));
        }

        clock.advance(Duration.ofMinutes(5));
        failToSignIn("alex", 4);
        assertEquals("alex", data.signIn("alex").user().username());
    }

    @Test
    void lockOutsDoubleUpToOneHour() throws Exception {
        data.register("alex");
        for (int minutes : new int[] {5, 10, 20, 40, 60, 60}) {
            failToSignIn("alex", 4);
            AccountException locked = refused(Kind.LOCKED_OUT,
                    () -> accounts.signIn("alex", "not the password".toCharArray()));
            assertEquals(Duration.ofMinutes(minutes), locked.retryAfter());
            clock.advance(Duration.ofMinutes(minutes));
        }
    }

    @Test
    void theRightPasswordForgetsFailuresAndLockOuts() throws Exception {
        data.register("alex");
        failToSignIn("alex", 4);
        refused(Kind.LOCKED_OUT, () -> accounts.signIn("alex", "not the password".toCharArray()));
        clock.advance(Duration.ofMinutes(5));
        failToSignIn("alex", 3);

        data.signIn("alex");
        accounts.signOut();

        failToSignIn("alex", 4);
        AccountException locked = refused(Kind.LOCKED_OUT,
                () -> accounts.signIn("alex", "not the password".toCharArray()));
        assertEquals(Duration.ofMinutes(5), locked.retryAfter());
    }

    @Test
    void failuresAreCountedPerAccount() throws Exception {
        data.register("alex");
        data.register("kim");
        failToSignIn("alex", 4);
        failToSignIn("kim", 4);
        failToSignIn("nobody", 12);

        assertEquals("kim", data.signIn("kim").user().username());
        refused(Kind.LOCKED_OUT, () -> accounts.signIn("alex", "not the password".toCharArray()));
    }

    @Test
    void failuresAndLockOutsSurviveARestart() throws Exception {
        data.register("alex");
        failToSignIn("alex", 3);
        data.close();

        data = TestModule.open(home, clock);
        accounts = data.accounts();
        failToSignIn("alex", 1);
        refused(Kind.LOCKED_OUT, () -> accounts.signIn("alex", "not the password".toCharArray()));
        clock.advance(Duration.ofMinutes(2));
        data.close();

        data = TestModule.open(home, clock);
        accounts = data.accounts();
        AccountException locked = refused(Kind.LOCKED_OUT, () -> data.signIn("alex"));
        assertEquals(Duration.ofMinutes(3), locked.retryAfter());

        clock.advance(Duration.ofMinutes(3));
        failToSignIn("alex", 4);
        AccountException lockedAgain = refused(Kind.LOCKED_OUT,
                () -> accounts.signIn("alex", "not the password".toCharArray()));
        assertEquals(Duration.ofMinutes(10), lockedAgain.retryAfter());
    }

    @Test
    void wrongPasswordsOfASignedInUserCountToo() throws Exception {
        data.registerAndSignIn("alex");
        for (int i = 0; i < 4; i++) {
            refused(Kind.WRONG_CREDENTIALS, () -> accounts.deleteRecordedData("not the password".toCharArray()));
        }

        refused(Kind.LOCKED_OUT, () -> accounts.deleteAccount("not the password".toCharArray()));
        refused(Kind.LOCKED_OUT, () -> accounts.changePassword(TestModule.password(),
                "a new passphrase 7".toCharArray()));
        assertTrue(accounts.current().isPresent());

        clock.advance(Duration.ofMinutes(5));
        accounts.changePassword(TestModule.password(), "a new passphrase 7".toCharArray());
    }

    // Changing the account ---------------------------------------------------------------------

    @Test
    void acknowledgingIsCarriedByTheCurrentSessionAndAnnounced() throws Exception {
        Session session = data.registerAndSignIn("alex");

        UserAccount acknowledged = accounts.acknowledgeAuthorizedUse();

        assertTrue(acknowledged.authorizedUseAcknowledged());
        assertEquals(session.user().id(), acknowledged.id());
        assertEquals(new Session(acknowledged, session.startedAt()), accounts.current().orElseThrow());
        data.settle();
        assertEquals(List.of(new AccountUpdated(acknowledged)), data.seen(AccountUpdated.class));

        accounts.signOut();
        assertTrue(data.signIn("alex").user().authorizedUseAcknowledged());
    }

    @Test
    void renamingIsCarriedByTheCurrentSessionAndAnnounced() throws Exception {
        Session session = data.registerAndSignIn("alex");

        UserAccount renamed = accounts.updateDisplayName("  Alex Miller ");

        assertEquals("Alex Miller", renamed.displayName());
        assertEquals("alex", renamed.username());
        assertEquals(session.user().lastSignInAt(), renamed.lastSignInAt());
        assertEquals(renamed, accounts.current().orElseThrow().user());
        assertEquals(session.startedAt(), accounts.current().orElseThrow().startedAt());
        data.settle();
        assertEquals(List.of(new AccountUpdated(renamed)), data.seen(AccountUpdated.class));

        assertEquals("alex", accounts.updateDisplayName(" ").displayName());
        accounts.signOut();
        assertEquals("alex", data.signIn("alex").user().displayName());
    }

    @Test
    void changingThePasswordReplacesIt() throws Exception {
        data.registerAndSignIn("alex");
        String before = data.column("SELECT password_hash FROM users").getFirst();

        accounts.changePassword(TestModule.password(), "a new passphrase 7".toCharArray());

        assertNotEquals(before, data.column("SELECT password_hash FROM users").getFirst());
        accounts.signOut();
        refused(Kind.WRONG_CREDENTIALS, () -> data.signIn("alex"));
        assertEquals("alex", accounts.signIn("alex", "a new passphrase 7".toCharArray()).user().username());
    }

    @Test
    void changingThePasswordNeedsTheCurrentOneAndAnAcceptableNewOne() throws Exception {
        data.registerAndSignIn("alexander.miller");

        refused(Kind.WRONG_CREDENTIALS,
                () -> accounts.changePassword("not the password".toCharArray(), "a new passphrase 7".toCharArray()));
        refused(Kind.WEAK_PASSWORD, () -> accounts.changePassword(TestModule.password(), "short".toCharArray()));
        refused(Kind.WEAK_PASSWORD,
                () -> accounts.changePassword(TestModule.password(), "Alexander.Miller".toCharArray()));

        accounts.signOut();
        assertEquals("alexander.miller", data.signIn("alexander.miller").user().username());
    }

    @Test
    void anOutdatedHashIsRenewedAtSignIn() throws Exception {
        data.register("alex");
        String weaker = new PasswordHasher(new PasswordHasher.Cost(32, 1, 1), new java.security.SecureRandom())
                .hash(TestModule.password());
        data.close();
        try (var connection = java.sql.DriverManager.getConnection(
                "jdbc:sqlite:" + home.resolve("terrascope.db").toString().replace('\\', '/'));
             var update = connection.prepareStatement("UPDATE users SET password_hash = ?")) {
            update.setString(1, weaker);
            update.executeUpdate();
        }
        data = TestModule.open(home, clock);
        accounts = data.accounts();

        data.signIn("alex");

        String renewed = data.column("SELECT password_hash FROM users").getFirst();
        assertTrue(renewed.startsWith("$argon2id$v=19$m=64,t=1,p=1$"), renewed);
        accounts.signOut();
        assertEquals("alex", data.signIn("alex").user().username());
    }

    @Test
    void whatNeedsASessionSaysSoWhenNobodyIsSignedIn() throws Exception {
        data.register("alex");

        refused(Kind.NOT_SIGNED_IN, accounts::acknowledgeAuthorizedUse);
        refused(Kind.NOT_SIGNED_IN, () -> accounts.updateDisplayName("Alex"));
        refused(Kind.NOT_SIGNED_IN,
                () -> accounts.changePassword(TestModule.password(), "a new passphrase 7".toCharArray()));
        refused(Kind.NOT_SIGNED_IN, () -> accounts.exportData(home.resolve("exports")));
        refused(Kind.NOT_SIGNED_IN, () -> accounts.deleteRecordedData(TestModule.password()));
        refused(Kind.NOT_SIGNED_IN, () -> accounts.deleteAccount(TestModule.password()));
        refused(Kind.NOT_SIGNED_IN, () -> data.settings().update(data.settings().current()));
    }

    // Deleting ---------------------------------------------------------------------------------

    private long recordSomething(String jobId) throws Exception {
        long userId = accounts.current().orElseThrow().user().id();
        data.change(settings -> settings.recordTerminalCommands(true));
        ScanResult result = Samples.completed(jobId, Samples.quickScanOf("192.168.1.0/24"), clock.instant(),
                Samples.host("192.168.1.10").mac("00:1A:2B:00:00:10").open(22, 443));
        data.publish(
                new ScanStarted(jobId, result.request(), result.startedAt()),
                new ScanFinished(jobId, result),
                new com.terrascope.core.Events.CaptureStarted("capture-" + jobId, "Wi-Fi", null, clock.instant()),
                new com.terrascope.core.Events.CaptureStopped("capture-" + jobId,
                        Samples.capture("capture-" + jobId, clock.instant(), 100, 10_000)),
                new com.terrascope.core.Events.TerminalOpened("terminal-" + jobId, clock.instant()),
                new com.terrascope.core.Events.TerminalCommand("terminal-" + jobId, "Get-NetAdapter",
                        clock.instant()),
                new com.terrascope.core.Events.TerminalClosed("terminal-" + jobId, clock.instant(), 1),
                new com.terrascope.core.Events.ViewShown("scanner", clock.instant()),
                new com.terrascope.core.Events.ViewHidden("scanner", clock.instant(), Duration.ofMinutes(2)));
        for (String table : RECORD_TABLES) {
            assertTrue(data.rows(table, userId) > 0, table + " has no rows to delete");
        }
        return userId;
    }

    private static final List<String> RECORD_TABLES = List.of("scans", "scan_hosts", "scan_open_ports", "devices",
            "device_sightings", "captures", "activity", "view_usage", "terminal_sessions", "terminal_commands");

    @Test
    void deletingRecordedDataNeedsThePassword() throws Exception {
        data.registerAndSignIn("alex");
        long userId = recordSomething("job-1");

        refused(Kind.WRONG_CREDENTIALS, () -> accounts.deleteRecordedData("not the password".toCharArray()));

        for (String table : RECORD_TABLES) {
            assertTrue(data.rows(table, userId) > 0, table);
        }
    }

    @Test
    void deletingRecordedDataRemovesTheRowsAndKeepsAccountAndSettings() throws Exception {
        data.registerAndSignIn("alex");
        long userId = recordSomething("job-1");
        data.forgetEvents();

        accounts.deleteRecordedData(TestModule.password());

        for (String table : RECORD_TABLES) {
            assertEquals(0, data.rows(table, userId), table);
        }
        assertEquals(0, data.number("SELECT COUNT(*) FROM findings"));
        assertEquals(1, data.number("SELECT COUNT(*) FROM users"));
        assertEquals(1, data.rows("settings", userId));
        assertTrue(data.settings().current().recordTerminalCommands());
        assertTrue(accounts.current().isPresent());
        assertEquals(List.of(), data.history().scans("", 10, 0));
        assertEquals(List.of(), data.inventory().devices(""));
        data.settle();
        assertEquals(List.of(RecordKind.ALL), data.changedKinds());
    }

    @Test
    void deletingTheAccountNeedsThePassword() throws Exception {
        data.registerAndSignIn("alex");

        refused(Kind.WRONG_CREDENTIALS, () -> accounts.deleteAccount("not the password".toCharArray()));

        assertTrue(accounts.current().isPresent());
        assertEquals(1, data.number("SELECT COUNT(*) FROM users"));
    }

    @Test
    void deletingTheAccountRemovesEverythingAndSignsOut() throws Exception {
        Session session = data.registerAndSignIn("alex");
        long userId = recordSomething("job-1");

        accounts.deleteAccount(TestModule.password());

        assertTrue(accounts.current().isEmpty());
        assertFalse(accounts.hasAnyAccount());
        assertEquals(0, data.rows("settings", userId));
        for (String table : RECORD_TABLES) {
            assertEquals(0, data.rows(table, userId), table);
        }
        data.settle();
        assertEquals(1, data.seen(SignedOut.class).size());
        assertEquals(session.user().id(), data.seen(SignedOut.class).getFirst().user().id());
        refused(Kind.WRONG_CREDENTIALS, () -> data.signIn("alex"));
    }

    @Test
    void aDeletedUserNameCanBeRegisteredAgainAsANewAccount() throws Exception {
        Session first = data.registerAndSignIn("alex");
        recordSomething("job-1");
        accounts.deleteAccount(TestModule.password());

        Session second = data.registerAndSignIn("alex");

        assertNotEquals(first.user().id(), second.user().id());
        assertEquals(List.of(), data.history().scans("", 10, 0));
        assertEquals(List.of(), data.inventory().devices(""));
    }

    @Test
    void deletedTextIsGoneFromTheDatabaseFiles() throws Exception {
        data.registerAndSignIn("alex");
        data.change(settings -> settings.recordTerminalCommands(true));
        String secret = "Connect-Server -Password hunter2-" + "x".repeat(40);
        data.publish(
                new com.terrascope.core.Events.TerminalOpened("terminal-1", clock.instant()),
                new com.terrascope.core.Events.TerminalCommand("terminal-1", secret, clock.instant()));
        assertTrue(databaseFilesContain(secret));

        accounts.deleteRecordedData(TestModule.password());

        assertFalse(databaseFilesContain(secret));
    }

    private boolean databaseFilesContain(String text) throws Exception {
        for (String name : List.of("terrascope.db", "terrascope.db-wal")) {
            Path file = home.resolve(name);
            if (java.nio.file.Files.exists(file) && new String(java.nio.file.Files.readAllBytes(file),
                    java.nio.charset.StandardCharsets.ISO_8859_1).contains(text)) {
                return true;
            }
        }
        return false;
    }
}
