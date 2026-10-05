package com.terrascope.data;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.AppEvent;
import com.terrascope.core.Events.CaptureSaved;
import com.terrascope.core.Events.CaptureStarted;
import com.terrascope.core.Events.CaptureStopped;
import com.terrascope.core.Events.DeviceFirstSeen;
import com.terrascope.core.Events.HostDiscovered;
import com.terrascope.core.Events.Notified;
import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.RecordsChanged;
import com.terrascope.core.Events.ScanFinished;
import com.terrascope.core.Events.ScanRecorded;
import com.terrascope.core.Events.ScanStarted;
import com.terrascope.core.Events.SignedIn;
import com.terrascope.core.Events.SignedOut;
import com.terrascope.core.Events.TerminalClosed;
import com.terrascope.core.Events.TerminalCommand;
import com.terrascope.core.Events.TerminalOpened;
import com.terrascope.core.Events.TrafficTick;
import com.terrascope.core.Events.ViewHidden;
import com.terrascope.core.Events.ViewShown;
import com.terrascope.core.Events.WebReviewFinished;
import com.terrascope.core.Events.WifiSurveyed;
import com.terrascope.core.Subscription;
import com.terrascope.model.account.UserSettings;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.wifi.WifiSurvey;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Stores what the bus announces, as far as the account it belongs to allows.
 *
 * <p><b>Whose it is.</b> Events carry no account. The recorder follows {@code SignedIn} and
 * {@code SignedOut} and binds every job, capture session, terminal and view to the account that
 * was signed in when its first event arrived. Later events of that id belong to that account,
 * also after it signed out and somebody else signed in. What arrives while nobody is signed in
 * belongs to nobody and is not stored.
 *
 * <p><b>What is allowed.</b> Decided when the event is stored, by the stored settings of the
 * owning account, never by the settings of whoever is signed in:
 * <ul>
 * <li>{@code recordScans}: the scan with its findings, and its line in the activity log;</li>
 * <li>{@code recordDevices}: the device inventory, and the "new device" line;</li>
 * <li>{@code recordCaptureSummaries}: the summary of a capture, the file it was saved to, and
 *     its line in the activity log;</li>
 * <li>{@code recordUsage}: time spent per screen, terminal sessions with their command counts,
 *     sign-ins and notices;</li>
 * <li>{@code recordTerminalCommands}: the text of commands;</li>
 * <li>{@code recordWifi}: Wi-Fi surveys (name, radio address, signal, channel and protection of
 *     each radio heard), at most one per {@link #WIFI_EVERY}; the first survey after
 *     {@link #WIFI_ACTIVITY_EVERY} without one also adds a line to the activity log. A survey
 *     belongs to whoever is signed in when it arrives.</li>
 * </ul>
 *
 * <p><b>Threads.</b> Handlers run on the bus dispatcher thread and only queue work; storing
 * happens on the database's writer thread, one transaction per event, in the order of the
 * events. What the recorder announces ({@code DeviceFirstSeen}, {@code ScanRecorded},
 * {@code RecordsChanged}) is published after the transaction is committed.
 */
final class Recorder implements AutoCloseable {

    private static final Logger LOG = System.getLogger(Recorder.class.getName());
    private static final int SAVED_FILES_REMEMBERED = 256;
    /** Surveys closer together than this are not stored again (auto-refresh runs every 10 s). */
    static final Duration WIFI_EVERY = Duration.ofMinutes(1);
    /** A stored survey adds a line to the activity log when the previous one is this much older. */
    static final Duration WIFI_ACTIVITY_EVERY = Duration.ofHours(1);

    private record SessionOfAccount(long userId, String sessionId) {
    }

    private final Database database;
    private final EventBus events;
    private final SettingsStore settings;
    private final Records records;
    private final DeviceInventory inventory;

    private final Owners jobs = new Owners();
    private final Owners captures = new Owners();
    private final Owners terminals = new Owners();
    private final Owners views = new Owners();
    private OptionalLong signedIn = OptionalLong.empty();

    /** Files of sessions whose summary is not stored yet. Used on the writer thread only. */
    private final Map<SessionOfAccount, String> savedBeforeStored = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<SessionOfAccount, String> eldest) {
            return size() > SAVED_FILES_REMEMBERED;
        }
    };

    private Subscription subscription;

    private Recorder(Database database, EventBus events, SettingsStore settings, Records records) {
        this.database = database;
        this.events = events;
        this.settings = settings;
        this.records = records;
        this.inventory = new DeviceInventory(records.devices());
    }

    /** Creates the recorder and subscribes it to the bus. */
    static Recorder start(Database database, EventBus events, SettingsStore settings, Records records) {
        Recorder recorder = new Recorder(database, events, settings, records);
        recorder.subscription = events.subscribe(AppEvent.class, recorder::on);
        return recorder;
    }

    /** Stops listening. What is queued is still stored when the database is closed or flushed. */
    @Override
    public void close() {
        subscription.close();
    }

    private void on(AppEvent event) {
        switch (event) {
            case SignedIn signIn -> onSignedIn(signIn);
            case SignedOut _ -> signedIn = OptionalLong.empty();
            case ScanStarted started -> jobs.of(started.jobId(), signedIn);
            case HostDiscovered discovered -> jobs.of(discovered.jobId(), signedIn);
            case ScanFinished finished -> onScanFinished(finished);
            case CaptureStarted started -> captures.of(started.sessionId(), signedIn);
            case TrafficTick tick -> captures.of(tick.sessionId(), signedIn);
            case CaptureStopped stopped -> onCaptureStopped(stopped);
            case CaptureSaved saved -> onCaptureSaved(saved);
            case TerminalOpened opened -> onTerminalOpened(opened);
            case TerminalCommand command -> onTerminalCommand(command);
            case TerminalClosed closed -> onTerminalClosed(closed);
            case ViewShown shown -> views.rebind(shown.viewId(), signedIn);
            case ViewHidden hidden -> onViewHidden(hidden);
            case Notified notified -> onNotified(notified);
            case WifiSurveyed surveyed -> onWifiSurveyed(surveyed);
            case WebReviewFinished finished -> onWebReviewFinished(finished);
            default -> {
            }
        }
    }

    private void onSignedIn(SignedIn event) {
        long userId = event.session().user().id();
        Instant at = event.session().startedAt();
        signedIn = OptionalLong.of(userId);
        store("a sign-in", userId, (connection, allowed) -> {
            if (!allowed.recordUsage()) {
                return List.of();
            }
            records.activity().append(connection, userId, at, ActivityKind.SIGNED_IN, "Signed in", "", null);
            return List.of(new RecordsChanged(RecordKind.ACTIVITY));
        });
    }

    private void onScanFinished(ScanFinished event) {
        OptionalLong owner = jobs.of(event.jobId(), signedIn);
        ScanResult result = event.result();
        if (owner.isEmpty() || !complete(result)) {
            return;
        }
        long userId = owner.getAsLong();
        store("the scan " + result.jobId(), userId, (connection, allowed) -> storeScan(connection, userId,
                allowed, result));
    }

    private List<AppEvent> storeScan(Connection connection, long userId, UserSettings allowed, ScanResult result)
            throws SQLException {
        Long scanId = null;
        if (allowed.recordScans()) {
            OptionalLong stored = records.scans().insert(connection, userId, result);
            if (stored.isEmpty()) {
                return List.of();
            }
            scanId = stored.getAsLong();
        }
        List<Device> firstSeen = allowed.recordDevices()
                ? inventory.record(connection, userId, result, scanId).firstSeen()
                : List.of();
        Instant at = result.finishedAt() == null ? result.startedAt() : result.finishedAt();

        List<AppEvent> announcements = new ArrayList<>();
        firstSeen.forEach(device -> announcements.add(new DeviceFirstSeen(device)));
        if (scanId != null) {
            announcements.add(new ScanRecorded(result.jobId(), scanId));
            announcements.add(new RecordsChanged(RecordKind.SCANS));
        }
        if (allowed.recordDevices()) {
            announcements.add(new RecordsChanged(RecordKind.DEVICES));
        }
        if (scanId != null) {
            records.activity().append(connection, userId, at, ActivityKind.SCAN,
                    ActivityText.scanTitle(result), ActivityText.scanDetail(result), scanId);
            announcements.add(new RecordsChanged(RecordKind.ACTIVITY));
        }
        if (!firstSeen.isEmpty()) {
            records.activity().append(connection, userId, at, ActivityKind.NEW_DEVICE,
                    ActivityText.newDevicesTitle(firstSeen), ActivityText.newDevicesDetail(firstSeen), scanId);
            announcements.add(new RecordsChanged(RecordKind.ACTIVITY));
        }
        return announcements;
    }

    private void onCaptureStopped(CaptureStopped event) {
        OptionalLong owner = captures.of(event.sessionId(), signedIn);
        CaptureSummary summary = event.summary();
        if (owner.isEmpty() || summary == null || summary.sessionId() == null || summary.startedAt() == null) {
            return;
        }
        long userId = owner.getAsLong();
        store("the capture " + summary.sessionId(), userId, (connection, allowed) -> {
            String savedEarlier = savedBeforeStored.remove(new SessionOfAccount(userId, summary.sessionId()));
            if (!allowed.recordCaptureSummaries()) {
                return List.of();
            }
            CaptureSummary kept = summary.savedFile() == null && savedEarlier != null
                    ? summary.withSavedFile(savedEarlier)
                    : summary;
            CaptureStore.Stored stored = records.captures().store(connection, userId, kept);
            if (stored.replaced()) {
                return List.of(new RecordsChanged(RecordKind.CAPTURES));
            }
            Instant at = kept.stoppedAt() == null ? kept.startedAt() : kept.stoppedAt();
            records.activity().append(connection, userId, at, ActivityKind.CAPTURE,
                    ActivityText.captureTitle(kept), ActivityText.captureDetail(kept), stored.captureId());
            return List.of(new RecordsChanged(RecordKind.CAPTURES), new RecordsChanged(RecordKind.ACTIVITY));
        });
    }

    private void onCaptureSaved(CaptureSaved event) {
        OptionalLong owner = captures.of(event.sessionId(), signedIn);
        if (owner.isEmpty() || event.file() == null) {
            return;
        }
        long userId = owner.getAsLong();
        String sessionId = event.sessionId();
        String file = event.file().toString();
        store("the file of the capture " + sessionId, userId, (connection, allowed) -> {
            if (!allowed.recordCaptureSummaries()) {
                return List.of();
            }
            if (records.captures().storeSavedFile(connection, userId, sessionId, file)) {
                return List.of(new RecordsChanged(RecordKind.CAPTURES));
            }
            savedBeforeStored.put(new SessionOfAccount(userId, sessionId), file);
            return List.of();
        });
    }

    private void onTerminalOpened(TerminalOpened event) {
        OptionalLong owner = terminals.of(event.terminalId(), signedIn);
        if (owner.isEmpty() || event.at() == null) {
            return;
        }
        long userId = owner.getAsLong();
        store("the terminal " + event.terminalId(), userId, (connection, allowed) -> {
            if (allowed.recordUsage()) {
                records.terminals().open(connection, userId, event.terminalId(), event.at());
            }
            return List.of();
        });
    }

    private void onTerminalCommand(TerminalCommand event) {
        OptionalLong owner = terminals.of(event.terminalId(), signedIn);
        if (owner.isEmpty() || event.at() == null || event.commandLine() == null) {
            return;
        }
        long userId = owner.getAsLong();
        store("a terminal command", userId, (connection, allowed) -> {
            if (allowed.recordUsage()) {
                records.terminals().countCommand(connection, userId, event.terminalId());
            }
            if (!allowed.recordTerminalCommands() || event.commandLine().isBlank()) {
                return List.of();
            }
            records.terminals().storeCommand(connection, userId, event.terminalId(), event.at(),
                    event.commandLine());
            records.activity().append(connection, userId, event.at(), ActivityKind.TERMINAL_COMMAND,
                    ActivityText.commandTitle(event.commandLine()), "", null);
            return List.of(new RecordsChanged(RecordKind.ACTIVITY));
        });
    }

    private void onTerminalClosed(TerminalClosed event) {
        OptionalLong owner = terminals.of(event.terminalId(), signedIn);
        if (owner.isEmpty() || event.at() == null) {
            return;
        }
        long userId = owner.getAsLong();
        int commands = Math.max(0, event.commandCount());
        store("the terminal " + event.terminalId(), userId, (connection, allowed) -> {
            if (!allowed.recordUsage()) {
                return List.of();
            }
            Optional<Instant> openedAt = records.terminals().close(connection, userId, event.terminalId(),
                    event.at(), commands);
            if (openedAt.isEmpty()) {
                return List.of();
            }
            Duration open = Duration.between(openedAt.get(), event.at());
            records.activity().append(connection, userId, event.at(), ActivityKind.TERMINAL,
                    "Used the terminal", ActivityText.terminalDetail(commands, open.isNegative() ? Duration.ZERO
                            : open), null);
            return List.of(new RecordsChanged(RecordKind.ACTIVITY));
        });
    }

    private void onViewHidden(ViewHidden event) {
        OptionalLong owner = views.release(event.viewId(), signedIn);
        if (owner.isEmpty() || event.at() == null || event.shownFor() == null) {
            return;
        }
        long userId = owner.getAsLong();
        Duration shownFor = event.shownFor().isNegative() ? Duration.ZERO : event.shownFor();
        store("the use of " + event.viewId(), userId, (connection, allowed) -> {
            if (allowed.recordUsage()) {
                records.usage().append(connection, userId, event.viewId(), event.at().minus(shownFor), shownFor);
            }
            return List.of();
        });
    }

    private void onNotified(Notified event) {
        if (signedIn.isEmpty() || event.at() == null || event.message() == null || event.message().isBlank()) {
            return;
        }
        long userId = signedIn.getAsLong();
        store("a notice", userId, (connection, allowed) -> {
            if (!allowed.recordUsage()) {
                return List.of();
            }
            records.activity().append(connection, userId, event.at(), ActivityKind.NOTICE,
                    ActivityText.shortened(event.message()),
                    event.advice() == null ? "" : ActivityText.shortened(event.advice()), null);
            return List.of(new RecordsChanged(RecordKind.ACTIVITY));
        });
    }

    private void onWifiSurveyed(WifiSurveyed event) {
        WifiSurvey survey = event.survey();
        if (signedIn.isEmpty() || survey == null) {
            return;
        }
        long userId = signedIn.getAsLong();
        store("a Wi-Fi survey", userId, (connection, allowed) -> {
            if (!allowed.recordWifi()) {
                return List.of();
            }
            Optional<Instant> previous = records.wifi().latest(connection, userId);
            if (previous.isPresent() && survey.takenAt().isBefore(previous.get().plus(WIFI_EVERY))) {
                return List.of();
            }
            records.wifi().insert(connection, userId, survey);
            List<AppEvent> announcements = new ArrayList<>();
            announcements.add(new RecordsChanged(RecordKind.WIFI));
            if (previous.isEmpty() || !survey.takenAt().isBefore(previous.get().plus(WIFI_ACTIVITY_EVERY))) {
                records.activity().append(connection, userId, survey.takenAt(), ActivityKind.WIFI,
                        ActivityText.wifiTitle(survey), ActivityText.wifiDetail(survey), null);
                announcements.add(new RecordsChanged(RecordKind.ACTIVITY));
            }
            return announcements;
        });
    }

    private void onWebReviewFinished(WebReviewFinished event) {
        if (signedIn.isEmpty() || event.at() == null) {
            return;
        }
        long userId = signedIn.getAsLong();
        store("a web review", userId, (connection, allowed) -> {
            if (!allowed.recordWebScans()) {
                return List.of();
            }
            int high = (int) event.findings().stream()
                    .filter(f -> f.severity() == com.terrascope.model.scan.Severity.HIGH).count();
            int medium = (int) event.findings().stream()
                    .filter(f -> f.severity() == com.terrascope.model.scan.Severity.MEDIUM).count();
            records.webReviews().insert(connection, userId, event.jobId(), event.at(), event.at(),
                    event.origins(), event.spider(), event.exchanges(), event.findings());
            records.activity().append(connection, userId, event.at(), ActivityKind.WEB_REVIEW,
                    ActivityText.webReviewTitle(event.origins(), event.spider()),
                    ActivityText.webReviewDetail(event.exchanges(), event.findings().size(), high, medium), null);
            return List.of(new RecordsChanged(RecordKind.WEB_REVIEWS), new RecordsChanged(RecordKind.ACTIVITY));
        });
    }

    /** What to store for an account, given what it allows; returns what to announce afterwards. */
    @FunctionalInterface
    private interface Storing {
        List<AppEvent> store(Connection connection, UserSettings allowed) throws SQLException;
    }

    private void store(String what, long userId, Storing storing) {
        database.<List<AppEvent>>writeLater(connection -> {
            Optional<UserSettings> allowed = settings.load(connection, userId);
            return allowed.isPresent() ? storing.store(connection, allowed.get()) : List.of();
        }).whenComplete((announcements, failure) -> {
            if (failure != null) {
                LOG.log(Level.WARNING, "Could not record " + what, failure);
            } else {
                announcements.forEach(events::publish);
            }
        });
    }

    private static boolean complete(ScanResult result) {
        return result != null && result.jobId() != null && result.request() != null
                && result.request().engine() != null && result.state() != null && result.startedAt() != null;
    }
}
