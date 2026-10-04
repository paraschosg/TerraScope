package com.terrascope.demo;

import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.ui.shell.ViewIds;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.SplittableRandom;
import java.util.UUID;
import java.nio.charset.StandardCharsets;

/**
 * The sample user's past: the devices of the sample network, the scans and captures of the last
 * weeks, terminal sessions, sign-ins and screen visits, all written through {@link AccountRecords}
 * in time order exactly as the recorder would have written them. Deterministic for a given "now".
 */
final class SampleWorld {

    /**
     * A finished world.
     *
     * @param createdAt   when the sample account was created
     * @param lastSignIn  the most recent recorded sign-in
     */
    record Built(List<SampleDevice> devices, AccountRecords records, Instant createdAt, Instant lastSignIn) {
    }

    /** One terminal session: when, how long, how many commands. */
    private record TerminalScript(double daysAgo, int minutes, int commands) {
    }

    private static final List<TerminalScript> TERMINALS = List.of(
            new TerminalScript(26.2, 14, 9),
            new TerminalScript(19.3, 6, 4),
            new TerminalScript(13.05, 22, 17),
            new TerminalScript(9.1, 4, 2),
            new TerminalScript(6.0, 3, 3),
            new TerminalScript(1.1, 11, 8),
            new TerminalScript(0.12, 5, 3));

    private record Step(Instant at, int order, Runnable action) {
    }

    private final Instant now;
    private final AccountRecords records = new AccountRecords();
    private final List<Step> steps = new ArrayList<>();
    private final List<Instant> starts = new ArrayList<>();
    private final SplittableRandom random = new SplittableRandom(2026);

    private SampleWorld(Instant now) {
        this.now = now;
    }

    static Built build(Instant now) {
        return new SampleWorld(now).assemble();
    }

    private Built assemble() {
        List<SampleDevice> devices = SampleDevices.create(now);
        for (ScanResult result : SampleScans.create(now, devices)) {
            scan(result);
        }
        List<CaptureSummary> captures = SampleCaptures.history(now);
        for (CaptureSummary summary : captures) {
            capture(summary);
        }
        for (int i = 0; i < TERMINALS.size(); i++) {
            terminal(TERMINALS.get(i), i);
        }
        Instant lastSignIn = signIns();
        chores();
        wifi();
        steps.sort(Comparator.comparing(Step::at).thenComparingInt(Step::order));
        for (Step step : steps) {
            step.action().run();
        }
        describeDevices(devices);
        return new Built(devices, records, SampleScans.at(now, 45.1), lastSignIn);
    }

    private void scan(ScanResult result) {
        starts.add(result.startedAt());
        add(result.finishedAt(), 1, () -> {
            AccountRecords.ScanStored stored = records.storeScan(result, true, true);
            records.log(result.finishedAt(), ActivityKind.SCAN, SampleRecorder.scanTitle(result),
                    SampleRecorder.scanDetail(result), stored.scanId());
            for (AccountRecords.StoredDevice device : stored.firstSeen()) {
                records.log(device.firstSeen(), ActivityKind.NEW_DEVICE, SampleRecorder.newDeviceTitle(device),
                        SampleRecorder.newDeviceDetail(device), null);
            }
            if (result.state() == ScanState.FAILED) {
                records.log(result.finishedAt().plusSeconds(1), ActivityKind.NOTICE, "The scan failed",
                        "Check the Wi-Fi connection, then scan again.", null);
            }
        });
        Instant from = result.startedAt().minusSeconds(40 + random.nextInt(60));
        Instant to = result.finishedAt().plusSeconds(60 + random.nextInt(120));
        visit(ViewIds.SCANNER, from, to);
        if (result.state() == ScanState.COMPLETED && random.nextInt(3) > 0) {
            Instant historyFrom = to.plusSeconds(5);
            visit(ViewIds.HISTORY, historyFrom, historyFrom.plusSeconds(60 + random.nextInt(240)));
            if (random.nextBoolean()) {
                Instant mapFrom = historyFrom.plusSeconds(320);
                visit(ViewIds.TOPOLOGY, mapFrom, mapFrom.plusSeconds(45 + random.nextInt(200)));
            }
        }
    }

    private void capture(CaptureSummary summary) {
        starts.add(summary.startedAt());
        add(summary.stoppedAt(), 2, () -> {
            CaptureRecord record = records.storeCapture(summary);
            records.log(summary.stoppedAt(), ActivityKind.CAPTURE, SampleRecorder.captureTitle(summary),
                    SampleRecorder.captureDetail(summary), record.id());
        });
        Instant from = summary.startedAt().minusSeconds(20 + random.nextInt(40));
        visit(ViewIds.CAPTURE, from, summary.stoppedAt().plusSeconds(90 + random.nextInt(400)));
    }

    private void terminal(TerminalScript script, int ordinal) {
        Instant opened = SampleScans.at(now, script.daysAgo());
        Instant closed = opened.plus(Duration.ofMinutes(script.minutes())).plusSeconds(random.nextInt(50));
        String id = UUID.nameUUIDFromBytes(("terrascope-sample-terminal-" + ordinal).getBytes(StandardCharsets.UTF_8))
                .toString();
        starts.add(opened);
        add(opened, 3, () -> records.terminalOpened(id, opened));
        for (int i = 0; i < script.commands(); i++) {
            Instant at = opened.plusMillis(Duration.between(opened, closed).toMillis() * (i + 1) / (script.commands() + 1));
            add(at, 3, () -> records.terminalCommand(id, at));
        }
        add(closed, 3, () -> {
            records.terminalClosed(id, closed, script.commands());
            records.log(closed, ActivityKind.TERMINAL, "Used the terminal",
                    SampleRecorder.terminalDetail(script.commands(), Duration.between(opened, closed)), null);
        });
        visit(ViewIds.TERMINAL, opened.minusSeconds(3), closed.plusSeconds(2));
    }

    /** A sign-in before every stretch of work that follows a pause of three hours or more. */
    private Instant signIns() {
        starts.sort(Comparator.naturalOrder());
        Instant lastSignIn = null;
        Instant previousStart = Instant.MIN;
        for (Instant start : starts) {
            if (Duration.between(previousStart, start).compareTo(Duration.ofHours(3)) >= 0) {
                Instant at = start.minusSeconds(120 + random.nextInt(240));
                lastSignIn = at;
                add(at, 0, () -> records.log(at, ActivityKind.SIGNED_IN, "Signed in", "", null));
                visit(ViewIds.DASHBOARD, at.plusSeconds(2), at.plusSeconds(50 + random.nextInt(150)));
            }
            previousStart = start;
        }
        return lastSignIn;
    }

    /** The odd visit to the account screen: one export and one change of settings. */
    private void chores() {
        Instant settings = SampleScans.at(now, 20.9);
        add(settings, 4, () -> records.log(settings, ActivityKind.SETTINGS, "Changed settings",
                "Captures now stop at 1,000,000 packets", null));
        visit(ViewIds.ACCOUNT, settings.minusSeconds(95), settings.plusSeconds(20));
        Instant export = SampleScans.at(now, 18.02);
        add(export, 4, () -> records.log(export, ActivityKind.EXPORT, "Exported all recorded data",
                "terrascope-alex-export.json", null));
        visit(ViewIds.ACCOUNT, export.minusSeconds(60), export.plusSeconds(35));
    }

    private void describeDevices(List<SampleDevice> devices) {
        for (SampleDevice device : devices) {
            if (device.label() == null && device.notes() == null) {
                continue;
            }
            records.find(device.address(), device.mac())
                    .ifPresent(stored -> records.describe(stored.id(), device.label(), device.notes()));
        }
    }

    private void visit(String viewId, Instant from, Instant to) {
        if (to.isAfter(now)) {
            to = now.minusSeconds(30);
        }
        if (!to.isAfter(from)) {
            return;
        }
        Instant end = to;
        add(end, 5, () -> records.visit(viewId, from, Duration.between(from, end)));
    }

    private void wifi() {
        for (double hoursAgo : new double[] {53.4, 4.2}) {
            Instant at = now.minusSeconds((long) (hoursAgo * 3600));
            add(at, 4, () -> {
                var survey = SampleWireless.surveyAt(at);
                records.storeWifi(survey);
                records.log(at, ActivityKind.WIFI, SampleWireless.activityTitle(survey),
                        SampleWireless.activityDetail(survey), null);
            });
        }
    }

    private void add(Instant at, int order, Runnable action) {
        steps.add(new Step(at, order, action));
    }
}
