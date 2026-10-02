package com.terrascope.auth;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.terrascope.core.Events.CaptureStarted;
import com.terrascope.core.Events.CaptureStopped;
import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.SettingsChanged;
import com.terrascope.core.Events.TerminalCommand;
import com.terrascope.core.Events.TerminalOpened;
import com.terrascope.core.Events.ViewHidden;
import com.terrascope.data.MutableClock;
import com.terrascope.data.Samples;
import com.terrascope.data.TestModule;
import com.terrascope.model.account.UserSettings;
import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.model.insights.Period;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.service.AccountException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static com.terrascope.data.Samples.host;
import static com.terrascope.data.Samples.quickScanOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Settings per account, what one account can see of another, and the export. */
class SettingsAndExportTest {

    @TempDir
    Path home;

    private TestModule data;
    private MutableClock clock;

    @BeforeEach
    void open() {
        data = TestModule.open(home);
        clock = data.clock();
    }

    @AfterEach
    void close() {
        data.close();
    }

    /** Scans, a capture, a terminal session with a stored command and tool usage for the signed-in account. */
    private void recordEverything(String prefix, String network) throws AccountException {
        data.change(settings -> settings.recordTerminalCommands(true));
        data.scanned(Samples.completed(prefix + "-job", quickScanOf(network + ".0/24"), clock.instant(),
                host(network + ".1").mac(prefix.equals("alex") ? "00:11:22:33:44:01" : "00:11:22:33:44:02")
                        .open(80)));
        data.publish(new CaptureStarted(prefix + "-capture", "Wi-Fi", null, clock.instant()),
                new CaptureStopped(prefix + "-capture", Samples.capture(prefix + "-capture", clock.instant(), 5, 500)),
                new TerminalOpened(prefix + "-terminal", clock.instant()),
                new TerminalCommand(prefix + "-terminal", "echo " + prefix + "-secret", clock.instant()),
                new ViewHidden(prefix + "-view", clock.instant(), Duration.ofSeconds(5)));
    }

    // Settings ---------------------------------------------------------------------------------

    @Test
    void whileSignedOutTheSettingsAreTheDefaults() throws Exception {
        assertEquals(UserSettings.defaults(), data.settings().current());
        data.registerAndSignIn("alex");
        data.change(settings -> settings.reducedMotion(true));

        data.accounts().signOut();

        assertEquals(UserSettings.defaults(), data.settings().current());
    }

    @Test
    void settingsAreKeptPerAccountAndAnnounced() throws Exception {
        data.register("kim");
        data.registerAndSignIn("alex");
        UserSettings changed = UserSettings.defaults().toBuilder().reducedMotion(true).terminalFontSize(18)
                .defaultTiming(ScanTiming.FAST).nmapPath("C:\\Tools\\nmap.exe").build();
        data.forgetEvents();

        data.settings().update(changed);

        assertEquals(changed, data.settings().current());
        data.settle();
        assertEquals(List.of(new SettingsChanged(changed)), data.seen(SettingsChanged.class));
        assertEquals(List.of(RecordKind.ACTIVITY), data.changedKinds());
        ActivityEntry noted = data.insights().recentActivity(1).getFirst();
        assertEquals(ActivityKind.SETTINGS, noted.kind());
        assertEquals("Reduced motion switched on, Nmap path changed, Default timing " + ScanTiming.FAST.label()
                + ", Terminal font size 18", noted.detail());

        data.signIn("kim");
        assertEquals(UserSettings.defaults(), data.settings().current());
        data.signIn("alex");
        assertEquals(changed, data.settings().current());
    }

    @Test
    void settingsSurviveARestart() throws Exception {
        data.registerAndSignIn("alex");
        data.change(settings -> settings.recordUsage(false).maxPacketsPerCapture(50_000));
        data.close();

        data = TestModule.open(home, clock);
        data.signIn("alex");

        assertFalse(data.settings().current().recordUsage());
        assertEquals(50_000, data.settings().current().maxPacketsPerCapture());
    }

    @Test
    void anUnchangedUpdateIsNotNoted() throws Exception {
        data.registerAndSignIn("alex");
        data.forgetEvents();

        data.settings().update(data.settings().current());

        data.settle();
        assertEquals(1, data.seen(SettingsChanged.class).size());
        assertEquals(List.of(), data.changedKinds());
        assertThrows(NullPointerException.class, () -> data.settings().update(null));
    }

    // Two accounts -----------------------------------------------------------------------------

    @Test
    void twoAccountsNeverSeeEachOthersRecords() throws Exception {
        data.registerAndSignIn("alex");
        recordEverything("alex", "192.168.1");
        long alexScan = data.history().scans("", 1, 0).getFirst().id();
        long alexDevice = data.inventory().devices("").getFirst().id();
        long alexCapture = data.history().captures(1, 0).getFirst().id();
        data.registerAndSignIn("kim");
        recordEverything("kim", "10.0.0");

        assertEquals(List.of("kim-job"), data.history().scans("", 10, 0).stream().map(scan -> scan.jobId()).toList());
        assertEquals(List.of(), data.history().scans("192.168.1", 10, 0));
        assertTrue(data.history().scan(alexScan).isEmpty());
        assertTrue(data.history().scanByJobId("alex-job").isEmpty());
        assertTrue(data.history().capture(alexCapture).isEmpty());
        assertEquals(List.of("kim-capture"), data.history().captures(10, 0).stream()
                .map(capture -> capture.summary().sessionId()).toList());
        assertEquals(List.of("10.0.0.1"), data.inventory().devices("").stream().map(device -> device.address())
                .toList());
        assertTrue(data.inventory().device(alexDevice).isEmpty());
        assertTrue(data.inventory().deviceOf("192.168.1.1", "00:11:22:33:44:01").isEmpty());
        assertEquals(List.of(), data.inventory().sightings(alexDevice, 10));
        assertTrue(data.insights().recentActivity(100).stream().noneMatch(entry -> entry.title().contains("alex")
                || entry.detail().contains("192.168.1")));
        assertEquals(1, data.insights().summary(Period.ALL_TIME).totals().scans());
        assertEquals(List.of("kim-view"), data.insights().summary(Period.ALL_TIME).toolUsage().stream()
                .map(usage -> usage.viewId()).toList());

        data.history().deleteScan(alexScan);
        data.history().deleteCapture(alexCapture);
        data.inventory().forget(alexDevice);
        assertThrows(java.util.NoSuchElementException.class, () -> data.inventory().markKnown(alexDevice));
        assertEquals(2, data.number("SELECT COUNT(*) FROM scans"));
        assertEquals(2, data.number("SELECT COUNT(*) FROM captures"));
        assertEquals(2, data.number("SELECT COUNT(*) FROM devices"));

        String export = Files.readString(data.accounts().exportData(home.resolve("exports")));
        assertFalse(export.contains("alex"), export);
        assertFalse(export.contains("00:11:22:33:44:01"), export);
        assertFalse(export.contains("192.168.1.0/24"), export);
    }

    @Test
    void deletingRecordedDataOfOneAccountLeavesTheOtherAlone() throws Exception {
        data.registerAndSignIn("alex");
        recordEverything("alex", "192.168.1");
        data.registerAndSignIn("kim");
        recordEverything("kim", "10.0.0");

        data.accounts().deleteRecordedData(TestModule.password());

        data.signIn("alex");
        assertEquals(1, data.history().scans("", 10, 0).size());
        assertEquals(1, data.inventory().devices("").size());
        assertEquals(1, data.history().captures(10, 0).size());
        assertTrue(data.settings().current().recordTerminalCommands());
    }

    // Export -----------------------------------------------------------------------------------

    @Test
    void theExportIsOneJsonFileWithEverythingAndNoHash() throws Exception {
        data.registerAndSignIn("alex");
        recordEverything("alex", "192.168.1");
        String storedHash = data.column("SELECT password_hash FROM users").getFirst();
        Path directory = home.resolve("my exports");

        Path file = data.accounts().exportData(directory);

        assertEquals(directory, file.getParent());
        assertTrue(file.getFileName().toString().matches("terrascope-alex-20260929-100000\\.json"),
                file.getFileName().toString());
        try (var files = Files.list(directory)) {
            assertEquals(List.of(file), files.toList());
        }
        String text = Files.readString(file, StandardCharsets.UTF_8);
        assertFalse(text.contains(storedHash));
        assertFalse(text.contains("argon2"));
        assertFalse(text.toLowerCase(java.util.Locale.ROOT).contains("password"));
        assertTrue(text.contains("\n  \""), "indented");

        JsonObject export = JsonParser.parseString(text).getAsJsonObject();
        assertEquals("TerraScope account export", export.get("format").getAsString());
        assertEquals("alex", export.getAsJsonObject("account").get("username").getAsString());
        assertTrue(export.getAsJsonObject("settings").get("recordTerminalCommands").getAsBoolean());
        JsonArray scans = export.getAsJsonArray("scans");
        assertEquals(1, scans.size());
        JsonObject result = scans.get(0).getAsJsonObject().getAsJsonObject("result");
        assertEquals("alex-job", result.get("jobId").getAsString());
        assertEquals("2026-09-29T08:00:00Z", result.get("startedAt").getAsString());
        assertEquals(1, export.getAsJsonArray("devices").size());
        assertEquals(1, export.getAsJsonArray("devices").get(0).getAsJsonObject().getAsJsonArray("sightings")
                .size());
        assertEquals(1, export.getAsJsonArray("captures").size());
        assertTrue(export.getAsJsonArray("activity").size() >= 4);
        assertEquals(1, export.getAsJsonArray("toolUsage").size());
        assertEquals(1, export.getAsJsonArray("terminalSessions").size());
        assertEquals("echo alex-secret", export.getAsJsonArray("terminalCommands").get(0).getAsJsonObject()
                .get("commandLine").getAsString());
    }

    @Test
    void aSecondExportInTheSameSecondGetsANameOfItsOwn() throws Exception {
        data.registerAndSignIn("alex");
        Path first = data.accounts().exportData(home);
        Path second = data.accounts().exportData(home);

        assertNotEquals(first, second);
        assertTrue(Files.exists(first) && Files.exists(second));
        assertEquals(2, data.insights().recentActivity(10).stream()
                .filter(entry -> entry.kind() == ActivityKind.EXPORT).count());
    }

    @Test
    void anExportThatCannotBeWrittenSaysSo() throws Exception {
        data.registerAndSignIn("alex");
        Path notADirectory = Files.writeString(home.resolve("a file"), "x");

        AccountException refusal = assertThrows(AccountException.class,
                () -> data.accounts().exportData(notADirectory));

        assertEquals(AccountException.Kind.STORAGE, refusal.kind());
        assertFalse(refusal.advice().isBlank());
    }
}
