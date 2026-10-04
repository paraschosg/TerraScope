package com.terrascope.demo;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.AppEvent;
import com.terrascope.core.Events.CaptureSaved;
import com.terrascope.core.Events.CaptureStarted;
import com.terrascope.core.Events.CaptureStopped;
import com.terrascope.core.Events.DeviceFirstSeen;
import com.terrascope.core.Events.Notified;
import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.RecordsChanged;
import com.terrascope.core.Events.ScanFinished;
import com.terrascope.core.Events.ScanRecorded;
import com.terrascope.core.Events.ScanStarted;
import com.terrascope.core.Events.SettingsChanged;
import com.terrascope.core.Events.SignedIn;
import com.terrascope.core.Events.SignedOut;
import com.terrascope.core.Events.TerminalClosed;
import com.terrascope.core.Events.TerminalCommand;
import com.terrascope.core.Events.TerminalOpened;
import com.terrascope.core.Events.ViewHidden;
import com.terrascope.core.Events.ViewShown;
import com.terrascope.core.Subscription;
import com.terrascope.model.account.UserSettings;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.model.scan.ScanResult;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Plays the data module's recorder for the sample services: stores what the bus announces in the
 * records of the account that was signed in when the first event of a job, session, terminal or
 * view arrived, honouring that account's recording settings, and publishes {@code DeviceFirstSeen},
 * {@code ScanRecorded} and {@code RecordsChanged} exactly as the real recorder does. Runs on the
 * bus's dispatcher thread; thread-safe.
 */
final class SampleRecorder implements AutoCloseable {

    private final EventBus events;
    private final SampleAccounts accounts;
    private final SampleTime time;
    private final Subscription subscription;
    private final Map<String, Long> owners = new HashMap<>();
    private final Map<String, Instant> terminalsOpened = new HashMap<>();
    private long signedInUser = -1;

    SampleRecorder(EventBus events, SampleAccounts accounts, SampleTime time) {
        this.events = events;
        this.accounts = accounts;
        this.time = time;
        this.subscription = events.subscribe(AppEvent.class, this::handle);
    }

    private synchronized void handle(AppEvent event) {
        switch (event) {
            case SignedIn signedIn -> {
                signedInUser = signedIn.session().user().id();
                log(signedInUser, signedIn.session().startedAt(), ActivityKind.SIGNED_IN, "Signed in", "", null);
            }
            case SignedOut ignored -> signedInUser = -1;
            case ScanStarted started -> bind(started.jobId());
            case ScanFinished finished -> scanFinished(finished);
            case CaptureStarted started -> bind(started.sessionId());
            case CaptureStopped stopped -> captureStopped(stopped);
            case CaptureSaved saved -> captureSaved(saved);
            case TerminalOpened opened -> terminalOpened(opened);
            case TerminalCommand command -> terminalCommand(command);
            case TerminalClosed closed -> terminalClosed(closed);
            case ViewShown shown -> bind("view:" + shown.viewId());
            case ViewHidden hidden -> viewHidden(hidden);
            case Notified notified -> {
                if (signedInUser >= 0) {
                    log(signedInUser, notified.at(), ActivityKind.NOTICE, notified.message(), notified.advice(), null);
                }
            }
            case SettingsChanged changed -> settingsChanged(changed);
            case com.terrascope.core.Events.WifiSurveyed surveyed -> wifiSurveyed(surveyed.survey());
            default -> {
            }
        }
    }

    private void scanFinished(ScanFinished finished) {
        long owner = owner(finished.jobId());
        AccountRecords records = records(owner);
        if (records == null) {
            return;
        }
        UserSettings settings = accounts.settingsOf(owner);
        ScanResult result = finished.result();
        AccountRecords.ScanStored stored = records.storeScan(result, settings.recordScans(), settings.recordDevices());
        Instant now = time.now();
        for (AccountRecords.StoredDevice device : stored.firstSeen()) {
            events.publish(new DeviceFirstSeen(device.toDevice(now)));
        }
        if (stored.scanId() > 0) {
            events.publish(new RecordsChanged(RecordKind.SCANS));
        }
        if (stored.devicesChanged()) {
            events.publish(new RecordsChanged(RecordKind.DEVICES));
        }
        if (stored.scanId() > 0) {
            events.publish(new ScanRecorded(finished.jobId(), stored.scanId()));
        }
        if (settings.recordScans()) {
            log(owner, result.finishedAt(), ActivityKind.SCAN, scanTitle(result), scanDetail(result),
                    stored.scanId() > 0 ? stored.scanId() : null);
        } else if (settings.recordUsage()) {
            log(owner, result.finishedAt(), ActivityKind.SCAN, "Ran a scan", "", null);
        }
        for (AccountRecords.StoredDevice device : stored.firstSeen()) {
            log(owner, device.firstSeen(), ActivityKind.NEW_DEVICE, newDeviceTitle(device),
                    newDeviceDetail(device), null);
        }
    }

    private void captureStopped(CaptureStopped stopped) {
        long owner = owner(stopped.sessionId());
        AccountRecords records = records(owner);
        if (records == null) {
            return;
        }
        UserSettings settings = accounts.settingsOf(owner);
        CaptureSummary summary = stopped.summary();
        if (settings.recordCaptureSummaries()) {
            var record = records.storeCapture(summary);
            events.publish(new RecordsChanged(RecordKind.CAPTURES));
            log(owner, summary.stoppedAt(), ActivityKind.CAPTURE, captureTitle(summary), captureDetail(summary),
                    record.id());
        } else if (settings.recordUsage()) {
            log(owner, summary.stoppedAt(), ActivityKind.CAPTURE, summary.live() ? "Captured traffic" : "Opened a capture file",
                    "", null);
        }
    }

    private void captureSaved(CaptureSaved saved) {
        AccountRecords records = records(owner(saved.sessionId()));
        if (records != null && records.captureSaved(saved.sessionId(), saved.file().toString()).isPresent()) {
            events.publish(new RecordsChanged(RecordKind.CAPTURES));
        }
    }

    private void terminalOpened(TerminalOpened opened) {
        long owner = bind(opened.terminalId());
        terminalsOpened.put(opened.terminalId(), opened.at());
        AccountRecords records = records(owner);
        if (records != null && accounts.settingsOf(owner).recordUsage()) {
            records.terminalOpened(opened.terminalId(), opened.at());
        }
    }

    private void terminalCommand(TerminalCommand command) {
        long owner = owner(command.terminalId());
        AccountRecords records = records(owner);
        if (records == null) {
            return;
        }
        UserSettings settings = accounts.settingsOf(owner);
        if (settings.recordUsage()) {
            records.terminalCommand(command.terminalId(), command.at());
        }
        if (settings.recordTerminalCommands()) {
            log(owner, command.at(), ActivityKind.TERMINAL_COMMAND, command.commandLine(), "", null);
        }
    }

    private void terminalClosed(TerminalClosed closed) {
        long owner = owner(closed.terminalId());
        Instant opened = terminalsOpened.remove(closed.terminalId());
        AccountRecords records = records(owner);
        if (records == null || !accounts.settingsOf(owner).recordUsage()) {
            return;
        }
        records.terminalClosed(closed.terminalId(), closed.at(), closed.commandCount());
        Duration length = opened == null ? Duration.ZERO : Duration.between(opened, closed.at());
        log(owner, closed.at(), ActivityKind.TERMINAL, "Used the terminal",
                terminalDetail(closed.commandCount(), length), null);
    }

    private void viewHidden(ViewHidden hidden) {
        long owner = owner("view:" + hidden.viewId());
        owners.remove("view:" + hidden.viewId());
        AccountRecords records = records(owner);
        if (records != null && accounts.settingsOf(owner).recordUsage()) {
            records.visit(hidden.viewId(), hidden.at().minus(hidden.shownFor()), hidden.shownFor());
        }
    }

    private void wifiSurveyed(com.terrascope.model.wifi.WifiSurvey survey) {
        AccountRecords records = records(signedInUser);
        if (records == null || !accounts.settingsOf(signedInUser).recordWifi()) {
            return;
        }
        List<com.terrascope.model.wifi.WifiSurvey> stored = records.wifiSurveys();
        Instant previous = stored.isEmpty() ? null : stored.getLast().takenAt();
        if (previous != null && survey.takenAt().isBefore(previous.plus(Duration.ofMinutes(1)))) {
            return;
        }
        records.storeWifi(survey);
        events.publish(new RecordsChanged(RecordKind.WIFI));
        if (previous == null || !survey.takenAt().isBefore(previous.plus(Duration.ofHours(1)))) {
            log(signedInUser, survey.takenAt(), ActivityKind.WIFI, SampleWireless.activityTitle(survey),
                    SampleWireless.activityDetail(survey), null);
        }
    }

    private void settingsChanged(SettingsChanged changed) {
        if (signedInUser >= 0) {
            log(signedInUser, time.now(), ActivityKind.SETTINGS, "Changed settings",
                    changed.settings().recordTerminalCommands() ? "Terminal commands are recorded" : "", null);
        }
    }

    // Binding ----------------------------------------------------------------------------------

    private long bind(String key) {
        return owners.computeIfAbsent(key, ignored -> signedInUser);
    }

    private long owner(String key) {
        return owners.getOrDefault(key, signedInUser);
    }

    private AccountRecords records(long owner) {
        return owner < 0 ? null : accounts.records(owner).orElse(null);
    }

    private void log(long owner, Instant at, ActivityKind kind, String title, String detail, Long reference) {
        AccountRecords records = records(owner);
        if (records == null) {
            return;
        }
        records.log(at, kind, title, detail, reference);
        events.publish(new RecordsChanged(RecordKind.ACTIVITY));
    }

    // Wording, shared with the sample history ----------------------------------------------------

    static String scanTitle(ScanResult result) {
        return "Scanned " + result.request().targets();
    }

    static String scanDetail(ScanResult result) {
        String found = count(result.hostsUp(), "host") + " up, " + count(result.openPorts(), "open port");
        return switch (result.state()) {
            case COMPLETED, RUNNING -> found;
            case CANCELLED -> "Stopped after " + seconds(result.duration()) + "; " + found;
            case FAILED -> "Failed: " + result.error();
        };
    }

    static String newDeviceTitle(AccountRecords.StoredDevice device) {
        String name = device.hostname() != null ? device.hostname()
                : device.vendor() != null ? device.vendor() + " device" : "Unknown device";
        return "New device: " + name;
    }

    static String newDeviceDetail(AccountRecords.StoredDevice device) {
        return device.address() + (device.mac() == null ? "" : " · " + device.mac());
    }

    static String captureTitle(CaptureSummary summary) {
        return summary.live() ? "Captured on " + summary.sourceName() : "Opened " + summary.sourceName();
    }

    static String captureDetail(CaptureSummary summary) {
        String detail = count(summary.packets(), "packet") + ", " + bytes(summary.bytes());
        if (summary.live()) {
            detail += " in " + seconds(summary.duration());
        }
        if (summary.stopReason() == com.terrascope.model.capture.CaptureStopReason.LIMIT_REACHED) {
            detail += " (stopped at the limit)";
        }
        return detail;
    }

    static String terminalDetail(int commands, Duration length) {
        return count(commands, "command") + ", " + seconds(length);
    }

    static String count(long value, String noun) {
        return String.format(Locale.ROOT, "%,d %s%s", value, noun, value == 1 ? "" : "s");
    }

    static String seconds(Duration duration) {
        long seconds = Math.max(0, duration.toSeconds());
        if (seconds < 60) {
            return seconds + " s";
        }
        long minutes = (seconds + 30) / 60;
        return minutes < 60 ? minutes + " min" : minutes / 60 + " h " + minutes % 60 + " min";
    }

    static String bytes(long bytes) {
        if (bytes < 1_000) {
            return bytes + " B";
        }
        String[] units = {"kB", "MB", "GB", "TB"};
        double value = bytes;
        int unit = -1;
        while (value >= 1_000 && unit < units.length - 1) {
            value /= 1_000;
            unit++;
        }
        return String.format(Locale.ROOT, value >= 100 ? "%.0f %s" : "%.1f %s", value, units[unit]);
    }

    @Override
    public void close() {
        subscription.close();
    }
}
