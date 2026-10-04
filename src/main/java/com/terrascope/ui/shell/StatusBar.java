package com.terrascope.ui.shell;

import com.terrascope.core.AppContext;
import com.terrascope.core.Events.CaptureStarted;
import com.terrascope.core.Events.CaptureStopped;
import com.terrascope.core.Events.ScanFinished;
import com.terrascope.core.Events.ScanStarted;
import com.terrascope.core.Events.SettingsChanged;
import com.terrascope.core.Events.TrafficTick;
import com.terrascope.core.Fx;
import com.terrascope.core.Subscription;
import com.terrascope.model.Availability;
import com.terrascope.model.account.UserSettings;
import com.terrascope.model.capture.FlowSample;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanPhase;
import com.terrascope.model.scan.ScanProgress;
import com.terrascope.service.ScanJob;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Motion;
import com.terrascope.ui.kit.StateMark;
import com.terrascope.ui.kit.Toolbars;
import com.terrascope.ui.kit.UiWork;
import javafx.animation.Animation;
import javafx.animation.FadeTransition;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.util.Duration;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The 28 px status bar of DESIGN §F, fed by events: activity as mark and words (idle, scanning
 * with progress, capturing with a packet count), scan engine, capture driver, and on the right
 * what the account records. Live numbers change at most once per second. JavaFX thread, except
 * that event handlers hop there themselves.
 */
final class StatusBar {

    private enum Activity { IDLE, SCANNING, CAPTURING, READING }

    private final AppContext app;
    private final HBox node;
    private final Label activity = new Label();
    private final ProgressBar progress = new ProgressBar(0);
    private final Label progressWords = new Label();
    private final Label engine = new Label("Engine: Built-in");
    private final Label driver = new Label("Capture: checking");
    private final Label recording = new Label();
    private final Timeline refresh;
    private final List<Subscription> subscriptions = new ArrayList<>();
    private final UiWork.Handle driverCheck;
    private FadeTransition pulse;

    private Activity state = Activity.IDLE;
    private String scanTargets = "";
    private ScanEngineKind scanEngine = ScanEngineKind.BUILT_IN;
    private String captureSource = "";
    private String captureSession = "";
    private long capturedPackets;
    private boolean disposed;
    private StateMark.Kind shownKind;

    StatusBar(AppContext app) {
        this.app = app;
        activity.getStyleClass().add("ts-status-activity");
        progress.setAccessibleText("Scan progress");
        Region spacer = Toolbars.spacer();
        node = new HBox(activity, progress, progressWords, separator(), engine, separator(), driver, spacer, recording);
        node.getStyleClass().add("ts-statusbar");
        node.setMinWidth(0);
        for (Label label : List.of(activity, progressWords, engine, driver, recording)) {
            label.setMinWidth(Region.USE_PREF_SIZE);
        }
        engine.setMinWidth(0);
        driver.setMinWidth(0);
        refresh = new Timeline(new KeyFrame(Duration.seconds(1), e -> render()));
        refresh.setCycleCount(Animation.INDEFINITE);

        subscriptions.add(app.events().subscribe(ScanStarted.class, Fx.on(this::scanStarted)));
        subscriptions.add(app.events().subscribe(ScanFinished.class, Fx.on(e -> scanFinished())));
        subscriptions.add(app.events().subscribe(CaptureStarted.class, Fx.on(this::captureStarted)));
        subscriptions.add(app.events().subscribe(TrafficTick.class, this::trafficTick));
        subscriptions.add(app.events().subscribe(CaptureStopped.class, Fx.on(this::captureStopped)));
        subscriptions.add(app.events().subscribe(SettingsChanged.class, Fx.on(e -> showRecording(e.settings()))));

        showRecording(app.settings().current());
        driverCheck = UiWork.run(() -> app.captures().availability(), this::showDriver,
                problem -> driver.setText("Capture: not available"));
        app.scans().running().ifPresent(this::adoptRunningScan);
        render();
    }

    HBox node() {
        return node;
    }

    void dispose() {
        disposed = true;
        refresh.stop();
        stopPulse();
        driverCheck.close();
        subscriptions.forEach(Subscription::close);
        subscriptions.clear();
    }

    private void adoptRunningScan(ScanJob job) {
        scanTargets = job.request().targets();
        scanEngine = job.request().engine();
        state = Activity.SCANNING;
    }

    private void scanStarted(ScanStarted event) {
        scanTargets = event.request().targets();
        scanEngine = event.request().engine();
        state = Activity.SCANNING;
        render();
    }

    private void scanFinished() {
        if (state == Activity.SCANNING) {
            state = Activity.IDLE;
        }
        render();
    }

    private void captureStarted(CaptureStarted event) {
        captureSession = event.sessionId();
        captureSource = event.sourceName();
        capturedPackets = 0;
        state = event.options() == null ? Activity.READING : Activity.CAPTURING;
        render();
    }

    private void trafficTick(TrafficTick tick) {
        long packets = 0;
        for (FlowSample flow : tick.flows()) {
            packets += flow.packets();
        }
        long added = packets;
        Fx.run(() -> {
            if (tick.sessionId().equals(captureSession)) {
                capturedPackets += added;
            }
        });
    }

    private void captureStopped(CaptureStopped event) {
        if (event.sessionId().equals(captureSession) && (state == Activity.CAPTURING || state == Activity.READING)) {
            state = app.scans().running().isPresent() ? Activity.SCANNING : Activity.IDLE;
        }
        render();
    }

    private void showDriver(Availability availability) {
        driver.setText("Capture: " + availability.title());
    }

    private void showRecording(UserSettings settings) {
        List<String> parts = new ArrayList<>();
        if (settings.recordScans()) {
            parts.add("scans");
        }
        if (settings.recordDevices()) {
            parts.add("devices");
        }
        if (settings.recordCaptureSummaries()) {
            parts.add("summaries");
        }
        if (settings.recordWifi()) {
            parts.add("Wi-Fi");
        }
        if (settings.recordUsage()) {
            parts.add("usage");
        }
        if (settings.recordTerminalCommands()) {
            parts.add("commands");
        }
        recording.setText(parts.isEmpty() ? "Recording: nothing" : "Recording: " + String.join(", ", parts));
    }

    private void render() {
        if (disposed) {
            return;
        }
        boolean scanning = state == Activity.SCANNING;
        progress.setVisible(scanning);
        progress.setManaged(scanning);
        progressWords.setVisible(scanning);
        progressWords.setManaged(scanning);
        engine.setText("Engine: " + scanEngine.label());
        switch (state) {
            case IDLE -> mark(StateMark.Kind.IDLE, "Idle");
            case SCANNING -> {
                mark(StateMark.Kind.ACTIVE, "Scanning " + scanTargets);
                Optional<ScanProgress> now = app.scans().running().map(ScanJob::progress);
                ScanProgress p = now.orElse(ScanProgress.starting());
                progress.setProgress(p.fraction());
                progressWords.setText(progressWords(p));
            }
            case CAPTURING -> mark(StateMark.Kind.ACTIVE,
                    "Capturing on " + captureSource + " · " + Formats.plural(capturedPackets, "packet", "packets"));
            case READING -> mark(StateMark.Kind.ACTIVE, "Reading " + captureSource);
        }
        activity.setAccessibleText(activity.getText());
        boolean live = state != Activity.IDLE;
        if (live && refresh.getStatus() != Animation.Status.RUNNING) {
            refresh.play();
        } else if (!live) {
            refresh.stop();
        }
        if (state == Activity.CAPTURING) {
            startPulse();
        } else {
            stopPulse();
        }
    }

    private void mark(StateMark.Kind kind, String words) {
        if (kind != shownKind) {
            shownKind = kind;
            activity.setGraphic(StateMark.of(kind));
        }
        activity.setText(words);
    }

    private static String progressWords(ScanProgress p) {
        if (p.phase() == ScanPhase.DISCOVERING && p.probesTotal() > 0) {
            return Formats.ofTotal(p.probesDone(), p.probesTotal(), "addresses");
        }
        if (p.hostsTotal() > 0 && p.phase() != ScanPhase.PREPARING) {
            return p.phase().label() + " · " + Formats.plural(p.hostsUp(), "device", "devices") + " up";
        }
        return p.phase().label();
    }

    /** The capturing disc breathes (1 to 0.35 to 1 in 1600 ms) unless motion is reduced. */
    private void startPulse() {
        if (Motion.reduced() || activity.getGraphic() == null) {
            stopPulse();
            return;
        }
        if (pulse != null && pulse.getNode() == activity.getGraphic()) {
            return;
        }
        stopPulse();
        pulse = new FadeTransition(Duration.millis(800), activity.getGraphic());
        pulse.setFromValue(1);
        pulse.setToValue(0.35);
        pulse.setAutoReverse(true);
        pulse.setCycleCount(Animation.INDEFINITE);
        pulse.play();
    }

    private void stopPulse() {
        if (pulse != null) {
            pulse.stop();
            if (pulse.getNode() != null) {
                pulse.getNode().setOpacity(1);
            }
            pulse = null;
        }
    }

    private static Region separator() {
        Region rule = new Region();
        rule.getStyleClass().add("ts-status-sep");
        return rule;
    }
}
