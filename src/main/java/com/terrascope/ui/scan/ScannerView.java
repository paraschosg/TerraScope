package com.terrascope.ui.scan;

import com.terrascope.core.AppContext;
import com.terrascope.core.Events.HostDiscovered;
import com.terrascope.core.Events.ScanFinished;
import com.terrascope.core.Events.ScanRecorded;
import com.terrascope.core.Events.ScanStarted;
import com.terrascope.core.Events.SettingsChanged;
import com.terrascope.core.Fx;
import com.terrascope.core.Subscription;
import com.terrascope.core.Threads;
import com.terrascope.fx3d.ScanProgressScene;
import com.terrascope.model.Availability;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.net.NetworkContext;
import com.terrascope.model.net.UpstreamNetwork;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.ScanDiff;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanPhase;
import com.terrascope.model.scan.ScanPlan;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanProgress;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.service.InvalidSpecException;
import com.terrascope.service.ScanException;
import com.terrascope.service.ScanJob;
import com.terrascope.service.ScanListener;
import com.terrascope.service.TerraScopeException;
import com.terrascope.ui.auth.AuthorizedUseNotice;
import com.terrascope.ui.kit.Banner;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.DialogBox;
import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Icons;
import com.terrascope.ui.kit.Problem;
import com.terrascope.ui.kit.StateMark;
import com.terrascope.ui.kit.Tips;
import com.terrascope.ui.kit.Tone;
import com.terrascope.ui.kit.Toolbars;
import com.terrascope.ui.kit.UiWork;
import com.terrascope.ui.shell.Command;
import com.terrascope.ui.shell.CommandTarget;
import com.terrascope.ui.shell.NavRequest;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import javafx.animation.PauseTransition;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.SplitPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Finds devices, open ports and services (DESIGN §F3, §J). The form on top plans the scan as the
 * user types (off the JavaFX thread, debounced); Start (Ctrl+Enter) asks before any public
 * address, then starts the job and becomes Stop. Below, the radar and the device list on the
 * left, the selected device on the right. A scan keeps running while the screen is hidden; when
 * shown again the screen joins whatever {@code ScanService.running()} reports. Stored scans open
 * through {@link NavRequest.ShowScan}.
 */
public final class ScannerView implements View, CommandTarget {

    static final double LEFT_WIDTH = 336;
    private static final long TEXT_INTERVAL_NANOS = 1_000_000_000L;

    private final UiContext ui;
    private final AppContext app;
    private final ZoneId zone;
    private final UiWork.Scope work;
    private final List<Subscription> subscriptions = new ArrayList<>();
    private final BorderPane root = new BorderPane();
    private final ScanForm form;
    private final VBox feedback = new VBox();
    private final ScanProgressScene radar;
    private final Label status = StateMark.label(StateMark.Kind.IDLE, "Ready");
    private final Label count = new Label();
    private final ProgressBar bar = new ProgressBar(0);
    private final Label progressDetail = new Label();
    private final Label devicesHeading = new Label();
    private final DeviceList devices = new DeviceList();
    private final HostDetail detail;
    private final ToggleButton compare = new ToggleButton("Compare with previous");
    private final Label compareNote = new Label();
    private final Button export = Buttons.compact(Buttons.withIcon(Buttons.secondary("Export…"), Icon.DOWNLOAD));
    private final SplitPane split = new SplitPane();
    private final PauseTransition textLater = new PauseTransition(javafx.util.Duration.seconds(1));
    private final Set<String> dismissed = new HashSet<>();
    private NetworkContext networkContext;
    /** Networks above this one (behind a mesh system or second router), found in the background. */
    private List<UpstreamNetwork> upstream = List.of();
    private List<String> planWarnings = List.of();

    private ScanSession session;
    private Banner startProblem;
    private DialogBox confirm;
    private ScheduledFuture<?> polling;
    private long planSeq;
    private long textAt;
    private ScanPhase textPhase;
    private boolean starting;
    private boolean stopping;
    private boolean shown;
    private boolean contextLoaded;
    private boolean disposed;
    private boolean dividerPlaced;

    public ScannerView(UiContext ui) {
        this.ui = ui;
        this.zone = ui.clock().getZone();
        this.app = ui.app();
        this.work = new UiWork.Scope(ui.toasts());
        this.form = new ScanForm(ScanProfile.builtIn(), app.settings().current().defaultTiming());
        this.radar = new ScanProgressScene();
        this.detail = new HostDetail(zone);
        radar.setReducedMotion(app.settings().current().reducedMotion());
        build();
        wire();
        showReady();
    }

    // View -----------------------------------------------------------------------------------------

    @Override
    public String id() {
        return ViewIds.SCANNER;
    }

    @Override
    public String title() {
        return "Scanner";
    }

    @Override
    public Node node() {
        return root;
    }

    @Override
    public void onShown() {
        if (disposed) {
            return;
        }
        shown = true;
        radar.play();
        if (!contextLoaded) {
            contextLoaded = true;
            loadContext();
        }
        reattach();
        ensurePolling();
    }

    @Override
    public void onHidden() {
        shown = false;
        radar.pause();
        stopPolling();
        textLater.stop();
    }

    @Override
    public void accept(NavRequest request) {
        switch (request) {
            case NavRequest.ScanTargets targets -> {
                form.setTarget(targets.targets());
                if (running()) {
                    ui.toasts().info("The targets are filled in for the next scan. A scan is still running.");
                } else {
                    form.startButton().requestFocus();
                }
            }
            case NavRequest.ShowScan show -> openStored(show.scanId());
            default -> {
            }
        }
    }

    @Override
    public boolean handle(Command command) {
        return switch (command) {
            case START_SCAN -> {
                if (!running()) {
                    startScan();
                }
                yield true;
            }
            case CLOSE -> {
                if (devices.selected() != null) {
                    devices.select(null);
                    yield true;
                }
                yield false;
            }
            default -> false;
        };
    }

    @Override
    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        shown = false;
        work.close();
        subscriptions.forEach(Subscription::close);
        subscriptions.clear();
        stopPolling();
        textLater.stop();
        form.stop();
        if (confirm != null) {
            confirm.close();
        }
        radar.dispose();
    }

    // Layout ---------------------------------------------------------------------------------------

    private void build() {
        root.getStyleClass().add("ts-scanner");
        var sheet = ScannerView.class.getResource("scanner.css");
        if (sheet != null) {
            root.getStylesheets().add(sheet.toExternalForm());
        }
        feedback.getStyleClass().add("ts-scan-feedback");
        ScanForm.show(feedback, false);
        VBox top = new VBox(form.node(), feedback);
        top.getStyleClass().add("ts-scan-top");
        root.setTop(top);

        StackPane radarHost = new StackPane(radar.node());
        radarHost.getStyleClass().add("ts-radar-host");
        radarHost.setPrefHeight(220);
        radarHost.setMinHeight(140);
        radarHost.setMaxHeight(220);
        VBox.setVgrow(radarHost, Priority.SOMETIMES);
        radar.node().setAccessibleText("Scan progress");

        count.getStyleClass().addAll("ts-mono", "ts-progress-count");
        count.setMinWidth(0);
        Region spacer = Toolbars.spacer();
        HBox statusRow = new HBox(8, status, spacer, count);
        statusRow.setAlignment(Pos.CENTER_LEFT);
        bar.setMaxWidth(Double.MAX_VALUE);
        bar.setAccessibleText("Scan progress");
        progressDetail.getStyleClass().add("ts-caption");
        progressDetail.setMinWidth(0);
        VBox progress = new VBox(6, statusRow, bar, progressDetail);
        progress.getStyleClass().add("ts-scan-progress");

        Label heading = new Label("DEVICES");
        heading.getStyleClass().add("ts-label");
        devicesHeading.getStyleClass().add("ts-caption");
        HBox listHeader = new HBox(8, heading, devicesHeading);
        listHeader.setAlignment(Pos.BASELINE_LEFT);
        listHeader.getStyleClass().add("ts-list-heading");
        VBox.setVgrow(devices.node(), Priority.ALWAYS);

        VBox left = new VBox(radarHost, progress, listHeader, devices.node());
        left.getStyleClass().add("ts-scan-left");
        left.setMinWidth(300);
        left.setPrefWidth(LEFT_WIDTH);
        left.setMaxWidth(440);
        SplitPane.setResizableWithParent(left, false);

        compare.getStyleClass().addAll("ts-btn-ghost", "ts-compact");
        compare.setGraphic(Icons.of(Icon.LAYERS));
        compare.setMnemonicParsing(false);
        compare.setMinWidth(Region.USE_PREF_SIZE);
        compare.setAccessibleText("Compare with previous scan");
        compareNote.getStyleClass().add("ts-caption");
        compareNote.setMinWidth(0);
        export.setAccessibleText("Export the scan as JSON or CSV");
        HBox resultBar = Toolbars.bar(compare, compareNote, Toolbars.spacer(), export);
        resultBar.getStyleClass().addAll("ts-hairline-top", "ts-result-bar");
        resultBar.setAlignment(Pos.CENTER_LEFT);

        VBox.setVgrow(detail.node(), Priority.ALWAYS);
        VBox right = new VBox(detail.node(), resultBar);
        right.getStyleClass().add("ts-scan-right");
        right.setMinWidth(420);

        split.getItems().addAll(left, right);
        split.setOrientation(Orientation.HORIZONTAL);
        split.getStyleClass().add("ts-scan-split");
        split.widthProperty().addListener((o, a, b) -> placeDivider(b.doubleValue()));
        root.setCenter(split);
    }

    private void placeDivider(double width) {
        if (!dividerPlaced && width > 0) {
            dividerPlaced = true;
            split.setDividerPositions(Math.min(0.6, LEFT_WIDTH / width));
        }
    }

    private void wire() {
        form.setOnChange(this::replan);
        form.setOnOpenSettings(() -> ui.navigator().show(ViewIds.ACCOUNT,
                new NavRequest.ShowSettings(NavRequest.ShowSettings.Category.ENGINES)));
        form.startButton().setOnAction(e -> {
            if (running()) {
                stop();
            } else {
                startScan();
            }
        });
        devices.setOnSelected(address -> {
            radar.select(address);
            refreshDetail();
        });
        radar.setOnHostSelected(devices::select);
        detail.setHandOffs(new HostDetail.HandOffs(
                host -> ui.navigator().show(ViewIds.TERMINAL,
                        new NavRequest.TerminalForDevice(host.address(), ScanWords.terminalCommand(host))),
                host -> ui.navigator().show(ViewIds.TOPOLOGY, new NavRequest.ShowDevice(host.address())),
                host -> ui.navigator().show(ViewIds.CAPTURE, new NavRequest.CaptureHost(host.address())),
                host -> {
                    form.setTarget(host.address());
                    if (!running()) {
                        form.startButton().requestFocus();
                    }
                }));
        compare.selectedProperty().addListener((o, a, b) -> refreshList());
        export.setOnAction(e -> exportResult());
        textLater.setOnFinished(e -> updateProgress(true));

        var events = app.events();
        subscriptions.add(events.subscribe(ScanStarted.class, Fx.on(this::onScanStarted)));
        subscriptions.add(events.subscribe(HostDiscovered.class, Fx.on(e -> {
            if (attachedTo(e.jobId())) {
                onHost(session, e.host());
            }
        })));
        subscriptions.add(events.subscribe(ScanFinished.class, Fx.on(e -> {
            if (attachedTo(e.jobId())) {
                onFinished(session, e.result());
            }
        })));
        subscriptions.add(events.subscribe(ScanRecorded.class, Fx.on(this::onRecorded)));
        subscriptions.add(events.subscribe(SettingsChanged.class, Fx.on(e -> {
            if (disposed) {
                return;
            }
            radar.setReducedMotion(e.settings().reducedMotion());
            checkNmap();
        })));
    }

    // Form and plan --------------------------------------------------------------------------------

    private void loadContext() {
        work.run(() -> app.scans().profiles(), profiles -> {
            form.setProfiles(profiles);
            replan();
        }, problem -> { });
        work.run(() -> app.network().context(), context -> {
            networkContext = context;
            Optional.ofNullable(context.suggestedTarget()).ifPresent(form::suggestTarget);
            work.run(() -> app.network().upstreamNetworks(), found -> {
                upstream = found;
                refreshFeedback();
            }, problem -> { });
            if (session == null) {
                showReady();
            }
            replan();
        }, problem -> replan());
        checkNmap();
    }

    private void checkNmap() {
        work.run(() -> app.scans().availability(ScanEngineKind.NMAP), form::setNmapAvailability,
                problem -> form.setNmapAvailability(Availability.missing("Nmap could not be checked",
                        problem.message(), problem.advice())));
    }

    /** Recomputes the plan sentence for what the form says now; stale answers are dropped. */
    void replan() {
        if (disposed) {
            return;
        }
        ScanRequest request = form.request();
        long seq = ++planSeq;
        if (request.targets().isBlank()) {
            form.showPrompt(ScanWords.EMPTY_TARGET);
            setPlanWarnings(List.of());
            return;
        }
        ScanProfile profile = form.profile().getValue();
        work.run(() -> attempt(() -> app.scans().plan(request)), result -> {
            if (seq != planSeq) {
                return;
            }
            if (result.problem() instanceof InvalidSpecException invalid) {
                form.showSpecError(invalid);
                setPlanWarnings(List.of());
            } else if (result.problem() != null) {
                form.showPrompt(Problem.of(result.problem()).message());
                setPlanWarnings(List.of());
            } else {
                ScanPlan plan = result.value();
                form.showPlan(ScanWords.planSentence(profile, request, plan), plan.warnings(), plan.commandLine());
                setPlanWarnings(plan.warnings());
            }
        });
    }

    private void setPlanWarnings(List<String> warnings) {
        List<String> next = List.copyOf(warnings);
        if (!next.equals(planWarnings)) {
            planWarnings = next;
            refreshFeedback();
        }
    }

        // Starting and stopping ------------------------------------------------------------------------

    /** Start scan: plans, asks before public addresses, then starts. */
    void startScan() {
        if (disposed || running() || starting) {
            return;
        }
        ScanRequest request = form.request();
        if (request.targets().isBlank()) {
            form.showTargetError("Type the addresses to scan, for example 192.168.1.0/24.");
            form.target().requestFocus();
            return;
        }
        clearStartProblem();
        setStarting(true);
        work.run(() -> attempt(() -> app.scans().plan(request)), result -> {
            if (result.problem() != null) {
                setStarting(false);
                startFailed(result.problem(), request);
                return;
            }
            ScanPlan plan = result.value();
            // Started before the typing pause ran out: the sentence must describe this scan, not the last one.
            form.stop();
            planSeq++;
            form.showPlan(ScanWords.planSentence(form.profile().getValue(), request, plan), plan.warnings(),
                    plan.commandLine());
            setPlanWarnings(plan.warnings());
            if (plan.needsPublicConfirmation() && !request.publicTargetsConfirmed()) {
                setStarting(false);
                confirmPublic(plan.publicTargets(), () -> launch(request.withPublicTargetsConfirmed()));
            } else {
                launch(request);
            }
        }, problem -> {
            setStarting(false);
            UiWork.toast(ui.toasts(), problem);
        });
    }

    private void confirmPublic(List<String> targets, Runnable go) {
        DialogBox box = new DialogBox(targets.size() == 1 ? "Scan a public address?" : "Scan public addresses?")
                .text(ScanWords.publicConfirmText(targets));
        box.cancel("Cancel");
        box.confirm(ScanWords.publicConfirmLabel(targets), go);
        box.setOnClosed(() -> {
            if (confirm == box) {
                confirm = null;
            }
        });
        confirm = box;
        box.show(ui.dialogs(), true);
    }

    private void launch(ScanRequest request) {
        if (disposed || running()) {
            return;
        }
        setStarting(true);
        ScanSession next = new ScanSession(request, ScanSession.Origin.OWN);
        Listener listener = new Listener(next);
        work.run(() -> attempt(() -> app.scans().start(request, listener)), result -> {
            setStarting(false);
            if (result.problem() != null) {
                startFailed(result.problem(), request);
                return;
            }
            next.setJob(result.value());
            dismissed.clear();
            display(next);
        }, problem -> {
            setStarting(false);
            UiWork.toast(ui.toasts(), problem);
        });
    }

    private void startFailed(Exception problem, ScanRequest request) {
        switch (problem) {
            case InvalidSpecException invalid -> {
                form.showSpecError(invalid);
                form.focusSpecError(invalid);
            }
            case ScanException scan -> {
                switch (scan.kind()) {
                    case NOT_ACKNOWLEDGED -> {
                        showStartProblem(scan, null, null);
                        new AuthorizedUseNotice(ui).showIfNeeded();
                    }
                    case PUBLIC_TARGETS_NOT_CONFIRMED -> confirmPublic(
                            Arrays.stream(request.targets().split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList(),
                            () -> launch(request.withPublicTargetsConfirmed()));
                    case NEEDS_ADMINISTRATOR -> showStartProblem(scan, "Use a connect scan", () -> retryAsConnect(request));
                    case ALREADY_RUNNING -> showStartProblem(scan, "Show the running scan", this::reattach);
                    case ENGINE_UNAVAILABLE -> showStartProblem(scan, "Use the built-in engine", () -> {
                        form.engine().setValue(ScanEngineKind.BUILT_IN);
                        clearStartProblem();
                    });
                    default -> showStartProblem(scan, null, null);
                }
            }
            default -> UiWork.toast(ui.toasts(), Problem.of(problem));
        }
    }

    /** The same scan without what needs administrator rights: a connect scan, no OS detection. */
    static ScanRequest connectScan(ScanRequest request) {
        Set<String> privileged = Set.of("-sS", "-sU", "-O", "--traceroute", "--osscan-guess");
        List<String> extra = request.extraNmapArguments().stream().filter(a -> !privileged.contains(a)).toList();
        return new ScanRequest(request.targets(), request.ports(), ScanProfile.CUSTOM, request.engine(),
                request.discoverHosts(), request.scanPorts(), request.detectServices(), false, request.timing(), extra,
                request.publicTargetsConfirmed());
    }

    private void retryAsConnect(ScanRequest failed) {
        ScanRequest retry = connectScan(failed);
        clearStartProblem();
        form.show(retry);
        launch(retry);
    }

    /** Stop: asks the job to stop; it finishes as cancelled shortly after. */
    void stop() {
        ScanSession current = session;
        if (current == null || !current.running() || stopping) {
            return;
        }
        ScanJob job = current.job();
        if (job == null) {
            return;
        }
        stopping = true;
        form.startButton().setDisable(true);
        form.startButton().setText("Stopping");
        work.run(job::cancel, null);
    }

    private void setStarting(boolean value) {
        starting = value;
        form.setStarting(value);
    }

    boolean running() {
        return session != null && session.running();
    }

    // Following a job ------------------------------------------------------------------------------

    /** Listener calls hop to the JavaFX thread in order and update their own session. */
    private final class Listener implements ScanListener {
        private final ScanSession target;

        Listener(ScanSession target) {
            this.target = target;
        }

        @Override
        public void onProgress(ScanProgress progress) {
            Fx.run(() -> ScannerView.this.onProgress(target, progress));
        }

        @Override
        public void onHost(Host host) {
            Fx.run(() -> ScannerView.this.onHost(target, host));
        }

        @Override
        public void onWarning(String message) {
            Fx.run(() -> {
                if (!disposed && target.warning(message) && target == session) {
                    refreshFeedback();
                }
            });
        }

        @Override
        public void onFailed(ScanException problem) {
            Fx.run(() -> {
                if (!disposed) {
                    target.fail(problem);
                    if (target == session) {
                        refreshFeedback();
                    }
                }
            });
        }

        @Override
        public void onFinished(ScanResult result) {
            Fx.run(() -> ScannerView.this.onFinished(target, result));
        }
    }

    private boolean attachedTo(String jobId) {
        return !disposed && session != null && session.origin() == ScanSession.Origin.ATTACHED
                && jobId.equals(session.jobId());
    }

    private void onScanStarted(ScanStarted started) {
        if (disposed || starting || (session != null && started.jobId().equals(session.jobId()))) {
            return;
        }
        if (session != null && session.running() && session.origin() == ScanSession.Origin.OWN) {
            return;
        }
        ScanSession next = new ScanSession(started.request(), ScanSession.Origin.ATTACHED);
        next.setJobId(started.jobId());
        dismissed.clear();
        display(next);
        work.run(() -> app.scans().running(), job -> job.filter(j -> j.id().equals(started.jobId())).ifPresent(j -> {
            if (session == next && next.job() == null) {
                next.setJob(j);
                ensurePolling();
            }
        }), problem -> { });
    }

    /** Joins the scan that runs now, if this screen does not follow it already. */
    void reattach() {
        if (disposed) {
            return;
        }
        work.run(() -> app.scans().running(), found -> found.ifPresent(job -> {
            if (disposed || job.state().finished()) {
                return;
            }
            if (session != null && job.id().equals(session.jobId())) {
                if (session.job() == null) {
                    session.setJob(job);
                }
                ensurePolling();
                return;
            }
            if (starting) {
                return;
            }
            ScanSession next = new ScanSession(job.request(), ScanSession.Origin.ATTACHED);
            next.setJob(job);
            next.setJoinedLate(true);
            next.progress(job.progress());
            dismissed.clear();
            clearStartProblem();
            display(next);
        }), problem -> { });
    }

    private void ensurePolling() {
        ScanSession current = session;
        if (!shown || disposed || polling != null || current == null || current.origin() != ScanSession.Origin.ATTACHED
                || !current.running() || current.job() == null) {
            return;
        }
        ScanJob job = current.job();
        polling = Threads.timer().scheduleAtFixedRate(() -> {
            ScanProgress latest = job.progress();
            Fx.run(() -> {
                if (!disposed && session == current) {
                    onProgress(current, latest);
                }
            });
        }, 0, 250, TimeUnit.MILLISECONDS);
    }

    private void stopPolling() {
        if (polling != null) {
            polling.cancel(false);
            polling = null;
        }
    }

    private void onProgress(ScanSession target, ScanProgress progress) {
        if (disposed) {
            return;
        }
        target.progress(progress);
        if (target == session) {
            updateProgress(false);
        }
    }

    private void onHost(ScanSession target, Host host) {
        if (disposed) {
            return;
        }
        boolean added = target.host(host);
        if (added) {
            lookupFresh(target, host, null);
        }
        if (target != session) {
            return;
        }
        devices.upsert(row(target, host.address()));
        mark(target, host);
        updateHeading();
        if (devices.selected() == null && target.hostCount() == 1) {
            devices.select(host.address());
        } else if (host.address().equals(devices.selected())) {
            refreshDetail();
        } else if (devices.selected() == null) {
            refreshDetail();
        }
    }

    private void onFinished(ScanSession target, ScanResult result) {
        if (disposed || !target.finish(result)) {
            return;
        }
        for (Host host : target.hosts()) {
            if (target.fresh(host.address()) == null) {
                lookupFresh(target, host, null);
            }
        }
        if (target.scanId() > 0) {
            loadComparison(target);
        } else if (!app.settings().current().recordScans()) {
            target.setCompare(ScanSession.Compare.NOT_RECORDED);
        }
        if (target != session) {
            return;
        }
        stopPolling();
        stopping = false;
        form.setRunning(false);
        form.setStarting(false);
        rebuildRadar();
        render();
        if (!shown) {
            ui.toasts().success("Scan finished. " + ScanWords.devicesHeading(target.hostCount(), target.freshCount()) + ".");
        }
    }

    private void onRecorded(ScanRecorded recorded) {
        if (disposed || session == null || !recorded.jobId().equals(session.jobId())) {
            return;
        }
        session.setScanId(recorded.scanId());
        if (!session.running()) {
            loadComparison(session);
        }
    }

    private void lookupFresh(ScanSession target, Host host, java.time.Instant since) {
        String address = host.address();
        String mac = host.mac();
        work.run(() -> isFresh(address, mac, since), fresh -> {
            target.setFresh(address, fresh);
            if (target == session) {
                if (devices.indexOf(address) >= 0) {
                    devices.upsert(row(target, address));
                }
                target.host(address).ifPresent(h -> mark(target, h));
                updateHeading();
                if (address.equals(devices.selected())) {
                    refreshDetail();
                }
            }
        }, problem -> { });
    }

    /** Not seen by this account before (or first seen by this very scan). Blocking. */
    private boolean isFresh(String address, String mac, java.time.Instant since) {
        Optional<Device> known = app.inventory().deviceOf(address, mac);
        return known.isEmpty() || (since != null && !known.get().firstSeen().isBefore(since));
    }

    private void loadComparison(ScanSession target) {
        long scanId = target.scanId();
        work.run(() -> {
            Optional<ScanRecord> earlier = app.history().previousOf(scanId);
            Optional<ScanDiff> changes = earlier.flatMap(r -> app.history().diff(r.id(), scanId));
            return new Comparison(earlier.orElse(null), changes.orElse(null));
        }, comparison -> {
            if (comparison.earlier() == null || comparison.diff() == null) {
                target.setCompare(ScanSession.Compare.NO_PREVIOUS);
            } else {
                target.compared(comparison.earlier(), comparison.diff());
            }
            if (target == session) {
                refreshList();
                refreshDetail();
                updateResultBar();
            }
        }, problem -> {
            target.setCompare(ScanSession.Compare.NO_PREVIOUS);
            if (target == session) {
                updateResultBar();
                refreshDetail();
            }
        });
    }

    private record Comparison(ScanRecord earlier, ScanDiff diff) {
    }

    // Stored scans and export ----------------------------------------------------------------------

    private void openStored(long scanId) {
        if (running()) {
            ui.toasts().info("A scan is running. Stop it or let it finish, then open the stored scan.");
            return;
        }
        work.run(() -> app.history().scan(scanId), found -> {
            if (found.isEmpty()) {
                ui.toasts().error("That scan is no longer in your history.", "It may have been deleted. History lists the "
                        + "scans you have.");
                return;
            }
            if (running()) {
                return;
            }
            ScanResult result = found.get();
            ScanSession stored = ScanSession.stored(result, scanId);
            dismissed.clear();
            clearStartProblem();
            form.show(result.request());
            display(stored);
            for (Host host : stored.hosts()) {
                lookupFresh(stored, host, result.startedAt());
            }
            loadComparison(stored);
        });
    }

    private void exportResult() {
        ScanResult result = session == null ? null : session.result();
        if (result == null) {
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Export scan");
        FileChooser.ExtensionFilter json = new FileChooser.ExtensionFilter("JSON, everything (*.json)", "*.json");
        FileChooser.ExtensionFilter csv = new FileChooser.ExtensionFilter("CSV, one row per port (*.csv)", "*.csv");
        chooser.getExtensionFilters().addAll(json, csv);
        chooser.setSelectedExtensionFilter(json);
        chooser.setInitialFileName(ScanExport.suggestedName(result, ScanExport.Format.JSON, zone));
        Window owner = root.getScene() == null ? null : root.getScene().getWindow();
        File chosen = chooser.showSaveDialog(owner);
        if (chosen == null) {
            return;
        }
        ScanExport.Format format = chooser.getSelectedExtensionFilter() == csv ? ScanExport.Format.CSV
                : ScanExport.Format.of(chosen.getName());
        Path file = chosen.toPath();
        if (!chosen.getName().toLowerCase(java.util.Locale.ROOT).endsWith("." + format.extension())) {
            file = file.resolveSibling(chosen.getName() + "." + format.extension());
        }
        Path target = file;
        work.run(() -> {
            write(target, ScanExport.write(result, format));
            return target;
        }, written -> ui.toasts().success("Exported the scan to " + written.getFileName() + "."));
    }

    static void write(Path file, String text) throws TerraScopeException {
        try {
            Files.writeString(file, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new TerraScopeException("The scan could not be written to " + file.getFileName() + ".",
                    "Choose another folder, or check that the file is not open in another program.", e);
        }
    }

    // Rendering ------------------------------------------------------------------------------------

    private void display(ScanSession next) {
        stopPolling();
        stopping = false;
        session = next;
        form.setRunning(next.running());
        devices.clear();
        compare.setSelected(false);
        rebuildRadar();
        render();
        if (!next.running() && devices.selected() == null && next.hostCount() > 0) {
            devices.select(next.hosts().getFirst().address());
        }
        ensurePolling();
    }

    /** Redraws every mark at full size (a finished scan, a new session); new marks then grow while scanning. */
    private void rebuildRadar() {
        radar.reset();
        if (session == null) {
            return;
        }
        radar.setProgress(session.running() ? session.progress().fraction() : progressOf(session));
        for (Host host : session.hosts()) {
            mark(session, host);
        }
        radar.setScanning(session.running());
        radar.select(devices.selected());
    }

    private static double progressOf(ScanSession target) {
        return target.state() == ScanState.COMPLETED ? 1 : target.progress().fraction();
    }

    private void render() {
        refreshList();
        updateProgress(true);
        refreshFeedback();
        updateResultBar();
        refreshDetail();
    }

    private void showReady() {
        updateProgress(true);
        updateHeading();
        devices.setPlaceholder("Devices appear here as the scan finds them.");
        refreshDetail();
        updateResultBar();
    }

    private DeviceList.Row row(ScanSession target, String address) {
        boolean comparing = comparing(target);
        return new DeviceList.Row(address, target.host(address).orElse(null), target.isFresh(address),
                comparing ? target.mark(address) : ScanSession.Mark.NONE, target.changeCount(address));
    }

    private boolean comparing(ScanSession target) {
        return compare.isSelected() && target.compare() == ScanSession.Compare.READY;
    }

    private void refreshList() {
        if (session == null) {
            devices.clear();
            updateHeading();
            return;
        }
        List<DeviceList.Row> rows = new ArrayList<>();
        for (String address : session.addresses(comparing(session))) {
            rows.add(row(session, address));
        }
        devices.setRows(rows);
        devices.setPlaceholder(session.running() ? "No devices yet. They appear here as they answer."
                : session.state() == ScanState.FAILED ? "The scan failed before any device answered."
                : "No device answered.");
        updateHeading();
    }

    private void mark(ScanSession target, Host host) {
        Boolean fresh = target.fresh(host.address());
        if (fresh == null) {
            return;
        }
        String label = host.hostnames().isEmpty() ? Formats.addressTail(host.address()) : host.hostnames().getFirst();
        radar.hostFound(host.address(), label, host.openPortCount(), fresh);
    }

    private void updateHeading() {
        if (session == null) {
            devicesHeading.setText("");
            return;
        }
        devicesHeading.setText(ScanWords.devicesHeading(session.hostCount(), session.freshCount()));
    }

    private void updateProgress(boolean force) {
        if (session == null) {
            StateMark.update(status, StateMark.Kind.IDLE, "Ready");
            count.setText("");
            bar.setProgress(0);
            progressDetail.setText("Nothing scanned yet.");
            return;
        }
        ScanProgress progress = session.progress();
        if (session.running()) {
            bar.setProgress(progress.fraction());
            radar.setProgress(progress.fraction());
            long now = System.nanoTime();
            boolean phaseChanged = progress.phase() != textPhase;
            if (!force && !phaseChanged && now - textAt < TEXT_INTERVAL_NANOS) {
                if (shown && textLater.getStatus() != javafx.animation.Animation.Status.RUNNING) {
                    textLater.setDuration(javafx.util.Duration.millis(Math.max(50, (TEXT_INTERVAL_NANOS - (now - textAt)) / 1e6)));
                    textLater.playFromStart();
                }
                return;
            }
            textAt = now;
            textPhase = progress.phase();
            StateMark.update(status, StateMark.Kind.ACTIVE, stopping ? "Stopping" : "Scanning");
            count.setText(ScanWords.progressCount(progress));
            progressDetail.setText(ScanWords.progressDetail(progress));
            bar.setAccessibleText("Scan progress: " + count.getText());
            return;
        }
        textLater.stop();
        textPhase = null;
        ScanResult result = session.result();
        bar.setProgress(progressOf(session));
        radar.setProgress(progressOf(session));
        StateMark.Kind kind = switch (result.state()) {
            case COMPLETED -> StateMark.Kind.ON;
            case CANCELLED -> StateMark.Kind.STOPPED;
            case FAILED -> StateMark.Kind.PROBLEM;
            case RUNNING -> StateMark.Kind.ACTIVE;
        };
        StateMark.update(status, kind, ScanWords.outcomeWord(result));
        count.setText(ScanWords.outcomeCount(result));
        progressDetail.setText(ScanWords.outcomeDetail(result));
        Tips.install(progressDetail, progressDetail.getText() + " · " + result.engineVersion() + " · "
                + Formats.dateTime(result.startedAt(), zone));
        bar.setAccessibleText("Scan " + ScanWords.outcomeWord(result).toLowerCase(java.util.Locale.ROOT));
    }

    private void refreshFeedback() {
        List<Node> banners = new ArrayList<>();
        if (startProblem != null) {
            banners.add(startProblem);
        }
        ScanSession current = session;
        if (current != null) {
            if (current.origin() == ScanSession.Origin.STORED && !dismissed.contains("stored")) {
                Banner stored = new Banner(Tone.INFO, "This is the scan of " + Formats.dateTime(current.result().startedAt(), zone)
                        + " from your history. Start scan runs it again with the settings above.");
                stored.setClosable(() -> dismiss("stored"));
                banners.add(stored);
            }
            if (current.joinedLate() && current.running() && !dismissed.contains("late")) {
                Banner late = new Banner(Tone.INFO, "This scan was started before the scanner opened. Devices found "
                        + "earlier appear when it finishes.");
                late.setClosable(() -> dismiss("late"));
                banners.add(late);
            }
            List<String> live = current.warnings().stream().filter(w -> !planWarnings.contains(w)).toList();
            if (!live.isEmpty() && !dismissed.contains("warnings")) {
                Banner warnings = new Banner(Tone.WARNING, "Check", String.join("\n", live));
                warnings.setClosable(() -> dismiss("warnings"));
                banners.add(warnings);
            }
            Banner failure = failureBanner(current);
            if (failure != null) {
                banners.add(failure);
            }
        }
        Banner above = upstreamBanner(current);
        if (above != null) {
            banners.add(above);
        }
        feedback.getChildren().setAll(banners);
        ScanForm.show(feedback, !banners.isEmpty());
    }

    /**
     * Offers to scan the networks above this one too, while the target does not name them yet.
     * Devices there answer through the router, so they are found without MAC addresses.
     */
    private Banner upstreamBanner(ScanSession current) {
        if (upstream.isEmpty() || dismissed.contains("upstream") || current != null && current.running()) {
            return null;
        }
        String target = form.target().getText();
        List<String> missing = upstream.stream().map(UpstreamNetwork::network)
                .filter(network -> !target.contains(network)).toList();
        if (missing.isEmpty()) {
            return null;
        }
        UpstreamNetwork first = upstream.getFirst();
        Banner banner = new Banner(Tone.INFO, "This network sits behind another router",
                "Your router is connected to " + first.router() + ", which runs " + String.join(", ", missing)
                        + ". Devices there can be scanned from here too; they show without MAC addresses or "
                        + "vendors, because those are only visible on the network this computer is on.");
        banner.setAction("Scan both", () -> {
            String base = target.isBlank() && networkContext != null && networkContext.suggestedTarget() != null
                    ? networkContext.suggestedTarget() : target.trim();
            form.target().setText(base.isEmpty() ? String.join(", ", missing) : base + ", " + String.join(", ", missing));
            startScan();
        });
        banner.setClosable(() -> dismiss("upstream"));
        return banner;
    }

    private Banner failureBanner(ScanSession current) {
        ScanException problem = current.failure();
        String error = current.result() == null ? null : current.result().error();
        if (problem == null && (error == null || current.state() != ScanState.FAILED)) {
            return null;
        }
        String text = problem == null ? error : problem.getMessage()
                + (problem.advice().isBlank() ? "" : " " + problem.advice());
        Banner banner = new Banner(Tone.DANGER, "The scan failed", text);
        if (problem != null && problem.kind() == ScanException.Kind.NEEDS_ADMINISTRATOR && !running()) {
            ScanRequest failed = current.request();
            banner.setAction("Use a connect scan", () -> retryAsConnect(failed));
        }
        return banner;
    }

    private void dismiss(String key) {
        dismissed.add(key);
        refreshFeedback();
    }

    private void showStartProblem(TerraScopeException problem, String action, Runnable run) {
        Banner banner = new Banner(Tone.DANGER, problem.getMessage(), problem.advice());
        if (action != null) {
            banner.setAction(action, run);
        }
        banner.setClosable(this::clearStartProblem);
        startProblem = banner;
        refreshFeedback();
    }

    private void clearStartProblem() {
        if (startProblem != null) {
            startProblem = null;
            refreshFeedback();
        }
    }

    private void updateResultBar() {
        ScanSession current = session;
        boolean finished = current != null && !current.running();
        export.setDisable(!finished);
        Tips.install(export, finished ? "Export the scan as JSON or CSV" : "Export becomes available when the scan is finished");
        boolean ready = current != null && current.compare() == ScanSession.Compare.READY;
        compare.setDisable(!ready);
        if (!ready && compare.isSelected()) {
            compare.setSelected(false);
        }
        String note;
        if (current == null) {
            note = "";
        } else {
            note = switch (current.compare()) {
                case WAITING -> current.running() ? "" : "Looking for an earlier scan";
                case NOT_RECORDED -> "Not recorded, so nothing to compare";
                case NO_PREVIOUS -> "No earlier scan of these targets";
                case READY -> {
                    ScanDiff diff = current.diff();
                    int total = diff.newHosts().size() + diff.goneHosts().size() + diff.portChanges().size();
                    yield "Earlier scan " + Formats.dateTime(current.previous().startedAt(), zone) + " · "
                            + (total == 0 ? "no changes" : Formats.plural(total, "change", "changes"));
                }
            };
        }
        compareNote.setText(note);
    }

    private void refreshDetail() {
        if (session == null) {
            EmptyState ready = new EmptyState(Icon.CROSSHAIR, ScanWords.READY_HEADLINE,
                    form.target().getText().isBlank() ? ScanWords.READY_BODY_NO_TARGET : ScanWords.READY_BODY);
            ready.setAction("Start scan", this::startScan);
            detail.showState(ready);
            return;
        }
        String selected = devices.selected();
        if (selected != null && session.host(selected).isPresent()) {
            detail.show(session, selected);
            return;
        }
        if (session.hostCount() == 0) {
            if (session.running()) {
                detail.showState(new EmptyState(Icon.CROSSHAIR, "Looking for devices",
                        "Devices appear in the list as they answer. The scan keeps running if you open another screen."));
            } else if (session.state() == ScanState.FAILED) {
                EmptyState failed = new EmptyState(Icon.ALERT_CIRCLE, "The scan failed",
                        session.failure() != null ? session.failure().getMessage() : session.result().error());
                failed.markAsProblem();
                detail.showState(failed);
            } else {
                detail.showState(new EmptyState(Icon.SEARCH, "No device answered",
                        RemoteNetwork.explain(session.request().targets(), networkContext, upstream).orElse(
                                "Check the target. Devices that block every probe stay hidden; in Custom, turn Find "
                                        + "devices first off to probe every address.")));
            }
            return;
        }
        detail.showState(new EmptyState(Icon.MONITOR, "Select a device",
                "Choose a device in the list to see its ports, services and certificates."));
    }

    // Small helpers --------------------------------------------------------------------------------

    /** The outcome of a call that may throw a service exception the screen needs by kind. */
    record Attempt<T>(T value, Exception problem) {
    }

    @FunctionalInterface
    interface Call<T> {
        T call() throws Exception;
    }

    static <T> Attempt<T> attempt(Call<T> call) throws Exception {
        try {
            return new Attempt<>(call.call(), null);
        } catch (InvalidSpecException | ScanException expected) {
            return new Attempt<>(null, expected);
        }
    }

    // For tests and snapshots ----------------------------------------------------------------------

    ScanProgressScene radar() {
        return radar;
    }

    ScanForm form() {
        return form;
    }

    ScanSession session() {
        return session;
    }

    DeviceList devices() {
        return devices;
    }

    HostDetail detail() {
        return detail;
    }

    VBox feedback() {
        return feedback;
    }

    ToggleButton compareToggle() {
        return compare;
    }

    boolean confirmShowing() {
        return confirm != null && confirm.showing();
    }

    DialogBox confirmDialog() {
        return confirm;
    }

    String progressText() {
        return count.getText() + " | " + progressDetail.getText();
    }

    String statusText() {
        return status.getText();
    }
}
