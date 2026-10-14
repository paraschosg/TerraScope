package com.terrascope.ui.capture;

import com.terrascope.core.Events.SettingsChanged;
import com.terrascope.core.Events.TrafficTick;
import com.terrascope.core.Fx;
import com.terrascope.core.Subscription;
import com.terrascope.core.Threads;
import com.terrascope.model.Availability;
import com.terrascope.model.capture.CaptureInterface;
import com.terrascope.model.capture.CaptureOptions;
import com.terrascope.model.capture.CaptureStats;
import com.terrascope.model.capture.CaptureStopReason;
import com.terrascope.model.capture.FilterProblem;
import com.terrascope.model.capture.PacketDetail;
import com.terrascope.model.capture.PacketField;
import com.terrascope.model.capture.PacketSummary;
import com.terrascope.service.CaptureAnalysis;
import com.terrascope.service.CaptureException;
import com.terrascope.service.CaptureListener;
import com.terrascope.service.CaptureService;
import com.terrascope.service.CaptureSession;
import com.terrascope.service.PacketStore;
import com.terrascope.service.PacketView;
import com.terrascope.service.PacketViewListener;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.Choices;
import com.terrascope.ui.kit.DialogBox;
import com.terrascope.ui.kit.Drawer;
import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.FormField;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Icons;
import com.terrascope.ui.kit.LoadingIndicator;
import com.terrascope.ui.kit.Motion;
import com.terrascope.ui.kit.StateMark;
import com.terrascope.ui.kit.Tips;
import com.terrascope.ui.kit.Toolbars;
import com.terrascope.ui.kit.SegmentedControl;
import com.terrascope.ui.kit.UiWork;
import com.terrascope.ui.shell.Command;
import com.terrascope.ui.shell.CommandTarget;
import com.terrascope.ui.shell.NavRequest;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import javafx.animation.Animation;
import javafx.animation.FadeTransition;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import javafx.util.Duration;

import java.io.File;
import java.nio.file.Path;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Captures and inspects packets (DESIGN §F4, §J): the connection list before a capture, then the
 * toolbar, the status line, the display filter, the packet list over the detail tree and hex dump,
 * and the statistics drawer. A capture keeps running while the screen is hidden; its session is
 * closed when another capture or file replaces it (after "Discard this capture?" when packets are
 * unsaved) and on {@link #dispose}. Ctrl+E starts or stops, Ctrl+/ focuses the display filter.
 */
public final class CaptureView implements View, CommandTarget {

    private static final DateTimeFormatter FILE_STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm", Locale.ROOT);

    private final UiContext ui;
    private final CaptureService captures;
    private final UiWork.Scope work;
    private final List<Subscription> subscriptions = new ArrayList<>();
    private final StackPane root = new StackPane();
    private final StartPage start = new StartPage();
    private final VBox workspace;

    private final ComboBox<CaptureInterface> connection = Choices.combo(List.of(),
            i -> i.up() || i.loopback() ? i.name() : i.name() + " (not connected)", null);
    private final TextField toolbarFilter = new TextField();
    private final Button startStop = Buttons.withIcon(Buttons.primary("Start capture"), Icon.PLAY);
    private final Button open = Buttons.withIcon(Buttons.secondary("Open capture…"), Icon.FOLDER);
    private final Button save = Buttons.withIcon(Buttons.secondary("Save capture as…"), Icon.SAVE);
    private final ToggleButton statisticsToggle = new ToggleButton("Statistics");
    /** Packets or flows in the main area. */
    enum Mode {
        PACKETS("Packets"), FLOWS("Flows");

        final String label;

        Mode(String label) {
            this.label = label;
        }
    }

    private final SegmentedControl<Mode> mode = new SegmentedControl<>(java.util.List.of(Mode.values()), m -> m.label,
            Mode.PACKETS);
    private final StackPane mainArea = new StackPane();
    private FlowsPane flows;

    private final StackPane statusMark = new StackPane();
    private final Label statusText = new Label();
    private final Label droppedText = new Label();
    private final Label captureFilterProblem = new Label();
    private final Button followStream = Buttons.compact(Buttons.withIcon(Buttons.ghost("Follow stream"), Icon.LINK));
    private final CheckBox followLatest = new CheckBox("Follow latest");

    private final FilterBar filterBar;
    private final PacketTable packets = new PacketTable();
    private final DetailPane detail;
    private final StatisticsPanel statistics;
    private final Drawer drawer;

    private final Throttle rowsThrottle = new Throttle(50, this::applyRows);
    private final Throttle liveThrottle = new Throttle(1000, this::applyLive);
    private final Throttle filterCheck = new Throttle(250, this::checkCaptureFilter);

    private Availability availability;
    private Optional<FilterProblem> captureFilterState = Optional.empty();
    private AutoCloseable activityWatch;
    private boolean watchStarting;
    private boolean shown;
    private volatile boolean disposed;
    private boolean syncingSelection;
    private boolean starting;
    private boolean stopping;

    private Live current;
    private Rows currentRows;
    private int viewGeneration;
    private String appliedFilter = "";
    private int pendingReselect = -1;
    private int detailIndex = -1;
    private int detailGeneration;
    private UiWork.Handle detailLoad;
    private FollowStreamDialog streamDialog;
    private Animation pulse;
    private StateMark.Kind statusKind;

    public CaptureView(UiContext ui) {
        this.ui = ui;
        this.detail = new DetailPane(ui.clock().getZone());
        this.captures = ui.app().captures();
        this.work = new UiWork.Scope(ui.toasts());
        this.filterBar = new FilterBar(captures::checkDisplayFilter, captures::displayFilterFields);
        this.statistics = new StatisticsPanel(work, captures::hostFilter, this::applyFilterText);
        this.drawer = new Drawer(Side.RIGHT, 360, "Statistics", statistics.node());

        root.getStyleClass().add("ts-capture");
        root.getStylesheets().add(stylesheet());
        root.setMinSize(0, 0);
        workspace = buildWorkspace();
        wireStartPage();
        wireToolbar();
        wirePacketsAndDetail();
        root.getChildren().setAll(start.node());

        statistics.setReducedMotion(ui.app().settings().current().reducedMotion());
        subscriptions.add(ui.app().events().subscribe(SettingsChanged.class,
                Fx.on(changed -> statistics.setReducedMotion(changed.settings().reducedMotion()))));
        subscriptions.add(ui.app().events().subscribe(TrafficTick.class, Fx.on(this::trafficTick)));
        checkDriver();
        updateControls();
    }

    /** The screen's own stylesheet; also for its dialogs, which live outside the screen's node. */
    static String stylesheet() {
        return java.util.Objects.requireNonNull(CaptureView.class.getResource("capture.css"), "capture.css is missing")
                .toExternalForm();
    }

    @Override
    public String id() {
        return ViewIds.CAPTURE;
    }

    @Override
    public String title() {
        return "Capture";
    }

    @Override
    public Node node() {
        return root;
    }

    // Lifecycle -----------------------------------------------------------------------------------

    @Override
    public void onShown() {
        shown = true;
        if (current == null) {
            watchActivity();
        }
        rowsThrottle.request();
        liveThrottle.request();
        updatePulse();
        updateScene();
    }

    @Override
    public void onHidden() {
        shown = false;
        stopWatchingActivity();
        updatePulse();
        updateScene();
    }

    @Override
    public void accept(NavRequest request) {
        switch (request) {
            case NavRequest.CaptureHost host -> applyFilterText(captures.hostFilter(host.address()));
            case NavRequest.OpenCaptureFile file -> confirmReplace(() -> openPath(file.file()));
            default -> {
            }
        }
    }

    @Override
    public boolean handle(Command command) {
        switch (command) {
            case TOGGLE_CAPTURE -> {
                if (running()) {
                    requestStop();
                } else {
                    requestStart();
                }
                return true;
            }
            case FOCUS_DISPLAY_FILTER -> {
                if (current == null) {
                    return false;
                }
                filterBar.focus();
                return true;
            }
            case CLOSE -> {
                if (drawer.isOpen()) {
                    drawer.setOpen(false);
                    return true;
                }
                return false;
            }
            default -> {
                return false;
            }
        }
    }

    @Override
    public void dispose() {
        disposed = true;
        shown = false;
        work.close();
        rowsThrottle.close();
        liveThrottle.close();
        filterCheck.close();
        subscriptions.forEach(Subscription::close);
        subscriptions.clear();
        stopWatchingActivity();
        if (pulse != null) {
            pulse.stop();
        }
        if (streamDialog != null) {
            streamDialog.close();
        }
        statistics.dispose();
        if (flows != null) {
            flows.dispose();
        }
        closeCurrent();
    }

    // Layout --------------------------------------------------------------------------------------

    private VBox buildWorkspace() {
        connection.setAccessibleText("Connection");
        connection.setPrefWidth(200);
        connection.setMinWidth(140);
        Tips.install(connection, "Connection to capture on");
        toolbarFilter.getStyleClass().add("ts-mono");
        toolbarFilter.setPromptText("Capture filter");
        Tips.install(toolbarFilter, "Capture filter, for example tcp port 443. Only matching packets are kept.");
        toolbarFilter.setAccessibleText("Capture filter");
        toolbarFilter.setPrefWidth(240);
        toolbarFilter.setMinWidth(120);
        HBox.setHgrow(toolbarFilter, Priority.SOMETIMES);
        statisticsToggle.getStyleClass().add("ts-btn-ghost");
        statisticsToggle.setGraphic(Icons.of(Icon.SIDEBAR));
        statisticsToggle.setMnemonicParsing(false);
        statisticsToggle.setMinWidth(Region.USE_PREF_SIZE);
        statisticsToggle.setAccessibleText("Show statistics");
        mode.setAccessibleText("Show packets or traffic flows");
        Tips.install(mode, "Packets: every packet. Flows: which devices talk to what, sized by bytes.");
        mode.valueProperty().addListener((obs, was, now) -> showMode(now));
        HBox toolbar = Toolbars.ruledBar(connection, toolbarFilter, startStop, Toolbars.separator(), open, save,
                Toolbars.separator(), mode, Toolbars.spacer(), statisticsToggle);
        toolbar.getStyleClass().add("ts-capture-toolbar");

        statusMark.getStyleClass().add("ts-status-mark");
        statusMark.setMinSize(16, 16);
        statusMark.setMaxSize(16, 16);
        statusText.getStyleClass().add("ts-status-text");
        statusText.setMinWidth(0);
        droppedText.getStyleClass().addAll("ts-caption", "ts-status-dropped");
        droppedText.setMinWidth(Region.USE_PREF_SIZE);
        captureFilterProblem.getStyleClass().addAll("ts-caption", "ts-capture-filter-problem");
        captureFilterProblem.setMinWidth(0);
        followLatest.setMnemonicParsing(false);
        followLatest.setMinWidth(Region.USE_PREF_SIZE);
        followLatest.selectedProperty().bindBidirectional(packets.followProperty());
        HBox status = Toolbars.bar(statusMark, statusText, droppedText, captureFilterProblem, Toolbars.spacer(),
                followStream, followLatest);
        status.getStyleClass().add("ts-capture-status");

        SplitPane split = new SplitPane(packets.node(), detail.node());
        split.setOrientation(javafx.geometry.Orientation.VERTICAL);
        split.setDividerPositions(0.55);
        split.getStyleClass().add("ts-capture-split");
        mainArea.getChildren().setAll(split);
        mainArea.setMinSize(0, 0);
        mainArea.setUserData(split);
        BorderPane centre = new BorderPane(mainArea);
        centre.setRight(drawer);
        centre.setMinSize(0, 0);
        VBox.setVgrow(centre, Priority.ALWAYS);
        VBox box = new VBox(toolbar, status, filterBar.node(), centre);
        box.getStyleClass().add("ts-capture-workspace");
        box.setMinSize(0, 0);
        return box;
    }

    private void wireStartPage() {
        start.filterField().textProperty().bindBidirectional(toolbarFilter.textProperty());
        toolbarFilter.textProperty().addListener((obs, was, now) -> filterCheck.request());
        start.startButton().setOnAction(e -> requestStart());
        start.openButton().setOnAction(e -> requestOpen());
        start.filterField().setOnAction(e -> requestStart());
        start.list().getSelectionModel().selectedItemProperty().addListener((obs, was, now) -> {
            if (!syncingSelection && now != null) {
                syncingSelection = true;
                connection.setValue(now);
                syncingSelection = false;
            }
            updateControls();
        });
        connection.valueProperty().addListener((obs, was, now) -> {
            if (!syncingSelection && now != null) {
                syncingSelection = true;
                start.list().getSelectionModel().select(now);
                syncingSelection = false;
            }
            updateControls();
        });
        start.list().setOnMouseClicked(e -> {
            if (e.getClickCount() == 2 && start.list().getSelectionModel().getSelectedItem() != null) {
                requestStart();
            }
        });
    }

    private void wireToolbar() {
        startStop.setOnAction(e -> {
            if (running()) {
                requestStop();
            } else {
                requestStart();
            }
        });
        open.setOnAction(e -> requestOpen());
        save.setOnAction(e -> requestSave());
        statisticsToggle.selectedProperty().bindBidirectional(drawer.openProperty());
        drawer.openProperty().addListener((obs, was, now) -> {
            statisticsToggle.setAccessibleText(now ? "Hide statistics" : "Show statistics");
            if (now) {
                if (current != null && current.live) {
                    statistics.ensureScene();
                }
                statistics.refresh();
            }
            updateScene();
        });
        followStream.setOnAction(e -> followSelected());
        filterBar.setOnApply(this::applyFilterText);
    }

    private void wirePacketsAndDetail() {
        packets.setOnSelected(this::packetSelected);
        packets.setOnFollowStream(s -> followSelected());
        packets.setOnFilterHost(address -> applyFilterText(captures.hostFilter(address)));
        detail.setOnApplyFilter(this::applyFilterText);
        detail.setOnPrepareFilter(expression -> {
            filterBar.setText(expression);
            filterBar.field().requestFocus();
            filterBar.field().positionCaret(expression.length());
        });
    }

    // Driver and connections ----------------------------------------------------------------------

    private record Setup(Availability availability, List<CaptureInterface> interfaces) {
    }

    private void checkDriver() {
        start.showLoading();
        work.run(() -> {
            Availability a = captures.availability();
            return new Setup(a, a.available() ? captures.interfaces() : List.of());
        }, this::showSetup, problem -> start.showError(problem, this::checkDriver));
    }

    private void showSetup(Setup setup) {
        availability = setup.availability();
        if (!availability.available()) {
            start.showDriverMissing(this::checkDriver, this::requestOpen);
            connection.getItems().clear();
        } else {
            start.setStartAvailable(true);
            start.showInterfaces(setup.interfaces());
            CaptureInterface chosen = connection.getValue();
            connection.getItems().setAll(start.list().getItems());
            syncingSelection = true;
            CaptureInterface selected = start.list().getSelectionModel().getSelectedItem();
            connection.setValue(chosen != null && connection.getItems().contains(chosen) ? chosen : selected);
            syncingSelection = false;
            if (shown && current == null) {
                watchActivity();
            }
        }
        updateControls();
    }

    private void watchActivity() {
        if (activityWatch != null || watchStarting || availability == null || !availability.available() || disposed) {
            return;
        }
        watchStarting = true;
        work.run(() -> captures.watchActivity(Fx.on(start::updateActivity)), handle -> {
            watchStarting = false;
            if (!shown || current != null || disposed) {
                closeQuietly(handle);
            } else {
                activityWatch = handle;
            }
        }, problem -> watchStarting = false);
    }

    private void stopWatchingActivity() {
        AutoCloseable handle = activityWatch;
        activityWatch = null;
        if (handle != null) {
            closeQuietly(handle);
        }
    }

    private static void closeQuietly(AutoCloseable handle) {
        Threads.io().execute(() -> {
            try {
                handle.close();
            } catch (Exception ignored) {
                // the watch ends either way
            }
        });
    }

    private void checkCaptureFilter() {
        String text = toolbarFilter.getText() == null ? "" : toolbarFilter.getText().trim();
        if (text.isEmpty()) {
            showCaptureFilter(text, Optional.empty());
            return;
        }
        work.run(() -> captures.checkCaptureFilter(text), problem -> showCaptureFilter(text, problem));
    }

    private void showCaptureFilter(String text, Optional<FilterProblem> problem) {
        String now = toolbarFilter.getText() == null ? "" : toolbarFilter.getText().trim();
        if (!now.equals(text)) {
            return;
        }
        captureFilterState = problem;
        FormField form = start.filterForm();
        if (problem.isPresent()) {
            form.showError(problem.get().message());
            captureFilterProblem.setText("Capture filter: " + problem.get().message());
            captureFilterProblem.setGraphic(Icons.of(Icon.ALERT_CIRCLE));
        } else {
            if (text.isEmpty()) {
                form.clearState();
            } else {
                form.showValid("Valid filter");
            }
            captureFilterProblem.setText("");
            captureFilterProblem.setGraphic(null);
        }
        toolbarFilter.pseudoClassStateChanged(FormField.INVALID, problem.isPresent());
        Tips.install(toolbarFilter, problem.map(FilterProblem::message).orElse(null));
        updateControls();
    }

    // Starting, stopping, opening -----------------------------------------------------------------

    private record Started(CaptureSession session, CaptureException driverMissing) {
    }

    private void requestStart() {
        if (running() || starting) {
            return;
        }
        if (availability == null || !availability.available()) {
            ui.toasts().warning("Packet capture needs Npcap. Install it, then choose Check again.");
            return;
        }
        CaptureInterface adapter = connection.getValue();
        if (adapter == null) {
            ui.toasts().info("Choose a connection to capture on.");
            return;
        }
        if (captureFilterState.isPresent()) {
            ui.toasts().error("The capture filter cannot be used: " + captureFilterState.get().message(),
                    "Fix the filter or clear it to capture everything.");
            return;
        }
        String filter = toolbarFilter.getText() == null ? "" : toolbarFilter.getText().trim();
        if (!adapter.up() && !adapter.loopback()) {
            confirmDisconnected(adapter, chosen -> confirmReplace(() -> startOn(chosen, filter)));
            return;
        }
        confirmReplace(() -> startOn(adapter, filter));
    }

    /**
     * Nothing arrives on an adapter that is not connected. Offers the connected adapter that
     * carries the default route instead, and still allows the disconnected one.
     */
    private void confirmDisconnected(CaptureInterface adapter, java.util.function.Consumer<CaptureInterface> start) {
        Optional<CaptureInterface> connected = connectedAlternative();
        DialogBox box = new DialogBox(adapter.name() + " is not connected");
        box.text(connected
                .map(other -> "Nothing will arrive on " + adapter.name() + " while it is disconnected. "
                        + other.name() + " carries this computer's network connection.")
                .orElse("Nothing will arrive on " + adapter.name() + " while it is disconnected."));
        box.cancel("Cancel");
        if (connected.isPresent()) {
            box.secondary("Capture on " + adapter.name() + " anyway", () -> start.accept(adapter));
            box.confirm("Capture on " + connected.get().name(), () -> {
                connection.setValue(connected.get());
                start.accept(connected.get());
            });
        } else {
            box.confirm("Capture anyway", () -> start.accept(adapter));
        }
        box.show(ui.dialogs(), true);
    }

    /** The connected adapter carrying the default route, else any connected non-loopback adapter. */
    private Optional<CaptureInterface> connectedAlternative() {
        List<CaptureInterface> items = connection.getItems();
        return items.stream().filter(i -> i.up() && i.carriesDefaultRoute()).findFirst()
                .or(() -> items.stream().filter(i -> i.up() && !i.loopback()).findFirst());
    }

    private void startOn(CaptureInterface adapter, String filter) {
        long max = Math.max(1, ui.app().settings().current().maxPacketsPerCapture());
        CaptureOptions options = CaptureOptions.defaults(adapter.id(), max).withCaptureFilter(filter);
        Live live = new Live(adapter.name(), true, adapter);
        starting = true;
        updateControls();
        work.run(() -> {
            try {
                CaptureSession session = captures.start(options, live);
                if (disposed) {
                    session.close();
                    return new Started(null, null);
                }
                return new Started(session, null);
            } catch (CaptureException e) {
                if (e.kind() == CaptureException.Kind.DRIVER_MISSING) {
                    return new Started(null, e);
                }
                throw e;
            }
        }, started -> {
            starting = false;
            if (started.driverMissing() != null) {
                ui.toasts().error(started.driverMissing());
                checkDriver();
                updateControls();
                return;
            }
            if (started.session() != null) {
                live.session = started.session();
                attach(live);
            }
        }, problem -> {
            starting = false;
            updateControls();
            UiWork.toast(ui.toasts(), problem);
        });
    }

    private void requestStop() {
        Live live = current;
        if (live == null || live.session == null || stopping) {
            return;
        }
        stopping = true;
        updateControls();
        CaptureSession session = live.session;
        work.run(session::stop, () -> {
            stopping = false;
            updateControls();
        });
    }

    private void requestOpen() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Open capture");
        chooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Capture files (*.pcap, *.pcapng)", "*.pcap", "*.pcapng", "*.cap"),
                new FileChooser.ExtensionFilter("All files", "*.*"));
        File file = chooser.showOpenDialog(window());
        if (file != null) {
            confirmReplace(() -> openPath(file.toPath()));
        }
    }

    private void openPath(Path path) {
        Path name = path.getFileName();
        Live live = new Live(name == null ? path.toString() : name.toString(), false, null);
        starting = true;
        updateControls();
        work.run(() -> {
            CaptureSession session = captures.open(path, live);
            if (disposed) {
                session.close();
                return null;
            }
            return session;
        }, session -> {
            starting = false;
            if (session != null) {
                live.session = session;
                attach(live);
            }
        }, problem -> {
            starting = false;
            updateControls();
            UiWork.toast(ui.toasts(), problem);
        });
    }

    private void requestSave() {
        Live live = current;
        if (live == null || live.session == null) {
            return;
        }
        if (appliedFilter.isBlank()) {
            chooseAndSave(live, "");
            return;
        }
        long all = live.count();
        int shownRows = packets.rowCount();
        DialogBox box = new DialogBox("Save capture as…")
                .text("Save every packet of this capture, or only the " + Formats.count(shownRows)
                        + " that match the display filter " + appliedFilter + "?");
        box.cancel("Cancel");
        String filter = appliedFilter;
        box.secondary("Only the " + Formats.count(shownRows) + " shown", () -> Fx.later(() -> chooseAndSave(live, filter)));
        box.confirm("All " + Formats.plural(all, "packet", "packets"), () -> Fx.later(() -> chooseAndSave(live, "")));
        box.show(ui.dialogs(), true);
    }

    private void chooseAndSave(Live live, String filter) {
        if (live != current || live.session == null) {
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Save capture as");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Capture files (*.pcap)", "*.pcap"));
        chooser.setInitialFileName("capture-" + FILE_STAMP.format(live.session.startedAt().atZone(ui.clock().getZone()))
                + ".pcap");
        File file = chooser.showSaveDialog(window());
        if (file == null) {
            return;
        }
        Path target = file.toPath();
        CaptureSession session = live.session;
        work.run(() -> session.saveAs(target, filter), written -> {
            if (filter.isBlank()) {
                live.savedPackets = Math.max(live.savedPackets, written);
            }
            Path name = target.getFileName();
            ui.toasts().success("Saved " + Formats.plural(written, "packet", "packets") + " to "
                    + (name == null ? target : name) + ".");
        });
    }

    private Window window() {
        return root.getScene() == null ? null : root.getScene().getWindow();
    }

    /** Runs {@code proceed} at once, or after "Discard this capture?" when packets would be lost. */
    void confirmReplace(Runnable proceed) {
        Live live = current;
        if (live == null || !live.unsaved()) {
            proceed.run();
            return;
        }
        DialogBox box = new DialogBox("Discard this capture?")
                .text("The " + Formats.plural(live.count(), "packet", "packets") + " captured on " + live.source
                        + " are not saved. A capture is kept only when you save it as a file.");
        box.cancel("Cancel");
        box.secondary("Save capture as…", () -> Fx.later(this::requestSave));
        box.confirmDanger("Discard capture", proceed);
        box.show(ui.dialogs(), true);
    }

    // Sessions ------------------------------------------------------------------------------------

    /**
     * One capture session as the screen follows it. The listener runs on background threads; it
     * only stores what it heard and asks for a throttled update on the JavaFX thread.
     */
    private final class Live implements CaptureListener {
        final String source;
        final boolean live;
        final CaptureInterface adapter;
        volatile CaptureSession session;
        volatile int packetCount;
        volatile CaptureStats stats;
        volatile CaptureStopReason stopReason;
        volatile CaptureException error;
        volatile boolean stopped;
        long savedPackets;
        boolean stopHandled;

        Live(String source, boolean live, CaptureInterface adapter) {
            this.source = source;
            this.live = live;
            this.adapter = adapter;
        }

        @Override
        public void onPackets(int count) {
            packetCount = count;
            liveThrottle.request();
        }

        @Override
        public void onStats(CaptureStats value) {
            stats = value;
            liveThrottle.request();
        }

        @Override
        public void onStopped(CaptureStopReason reason, CaptureException failure) {
            stopReason = reason;
            error = failure;
            stopped = true;
            Fx.later(() -> stoppedOnFx(this));
        }

        long count() {
            CaptureStats s = stats;
            return Math.max(packetCount, s == null ? 0 : s.packets());
        }

        boolean running() {
            return session != null && !stopped;
        }

        boolean unsaved() {
            return live && count() > savedPackets;
        }
    }

    /** The rows of one display filter over one session. */
    private final class Rows implements PacketViewListener {
        final Live owner;
        final String filter;
        final int generation;
        volatile PacketView view;
        volatile int count;
        volatile boolean complete;

        Rows(Live owner, String filter, int generation) {
            this.owner = owner;
            this.filter = filter;
            this.generation = generation;
        }

        @Override
        public void onRows(int rowCount, boolean done) {
            count = rowCount;
            complete = done;
            rowsThrottle.request();
        }
    }

    private void attach(Live live) {
        closeCurrent();
        current = live;
        stopWatchingActivity();
        start.setPendingFilter(null, null);
        packets.resetTimeBase();
        packets.followProperty().set(true);
        detail.clear();
        detailIndex = -1;
        pendingReselect = -1;
        statistics.setSession(live.session.analysis(), live.live && !live.stopped,
                live.adapter == null ? List.of() : live.adapter.addresses());
        flowsPane().setSession(live.session, live.live && !live.stopped,
                live.adapter == null ? List.of() : live.adapter.addresses());
        statistics.setFilter(appliedFilter);
        if (live.live && drawer.isOpen()) {
            statistics.ensureScene();
        }
        root.getChildren().setAll(workspace);
        String filter = appliedFilter.isBlank() || captures.checkDisplayFilter(appliedFilter).isEmpty() ? appliedFilter : "";
        openView(filter);
        updateStatus();
        updateControls();
        updatePulse();
        updateScene();
        if (drawer.isOpen()) {
            statistics.refresh();
        }
        if (live.stopped) {
            stoppedOnFx(live);
        }
    }

    private void closeCurrent() {
        if (detailLoad != null) {
            detailLoad.close();
            detailLoad = null;
        }
        if (streamDialog != null) {
            streamDialog.close();
            streamDialog = null;
        }
        Rows rows = currentRows;
        currentRows = null;
        viewGeneration++;
        packets.detach();
        if (rows != null && rows.view != null) {
            rows.view.close();
        }
        Live live = current;
        current = null;
        if (live != null && live.session != null) {
            live.session.close();
        }
        detail.clear();
        detailIndex = -1;
    }

    private void stoppedOnFx(Live live) {
        if (live != current || live.session == null || live.stopHandled) {
            return;
        }
        live.stopHandled = true;
        statistics.setLive(false);
        flowsPane().setLive(false);
        updateStatus();
        updateControls();
        updatePulse();
        updateScene();
        rowsThrottle.request();
        if (drawer.isOpen()) {
            statistics.refresh();
        }
        CaptureStopReason reason = live.stopReason;
        if (reason == CaptureStopReason.LIMIT_REACHED) {
            ui.toasts().warning("Capture stopped at " + Formats.plural(live.count(), "packet", "packets") + ".");
        } else if (reason == CaptureStopReason.ERROR || reason == CaptureStopReason.INTERFACE_LOST) {
            if (live.error != null) {
                ui.toasts().error(live.error);
            } else {
                ui.toasts().error(reason.label() + ".", "Start the capture again.");
            }
        }
    }

    private void openView(String filter) {
        Live live = current;
        if (live == null || live.session == null) {
            return;
        }
        int generation = ++viewGeneration;
        Rows rows = new Rows(live, filter, generation);
        int keep = packets.selectedPacket() >= 0 ? packets.selectedPacket() : pendingReselect;
        PacketStore store = live.session.packets();
        work.run(() -> {
            PacketView view = store.view(filter, rows);
            rows.view = view;
            return view;
        }, view -> {
            if (current != live || generation != viewGeneration) {
                view.close();
                return;
            }
            Rows old = currentRows;
            currentRows = rows;
            pendingReselect = keep;
            packets.attach(store, view);
            if (old != null && old.view != null) {
                old.view.close();
            }
            appliedFilter = filter;
            filterBar.setApplied(filter);
            if (filterBar.text().isEmpty() && !filter.isEmpty()) {
                filterBar.setText(filter);
            }
            statistics.setFilter(filter);
            flowsPane().setFilter(filter);
            if (drawer.isOpen()) {
                statistics.refresh();
            }
            rows.count = Math.max(rows.count, view.size());
            applyRows();
        }, problem -> UiWork.toast(ui.toasts(), problem));
    }

    /** Applies a display filter (or remembers it for the next capture when there is none). */
    void applyFilterText(String filter) {
        String text = filter == null ? "" : filter.trim();
        filterBar.setText(text);
        if (!text.isEmpty() && captures.checkDisplayFilter(text).isPresent()) {
            filterBar.focus();
            return;
        }
        if (current == null) {
            appliedFilter = text;
            filterBar.setApplied(text);
            start.setPendingFilter(text, () -> applyFilterText(""));
            return;
        }
        openView(text);
    }

    // Updates -------------------------------------------------------------------------------------

    private void applyRows() {
        Rows rows = currentRows;
        if (rows == null || rows.view == null || rows.owner != current) {
            return;
        }
        int count = Math.min(rows.count, rows.view.size());
        packets.grow(count);
        if (pendingReselect >= 0) {
            if (packets.selectPacket(pendingReselect)) {
                pendingReselect = -1;
            } else if (rows.complete) {
                // every packet has been tested and the selected one did not pass the filter
                pendingReselect = -1;
                detail.clear();
                detailIndex = -1;
            }
        }
        filterBar.setShown(rows.filter.isBlank() ? "" : CaptureText.shown(packets.rowCount(), rows.complete));
        updatePlaceholder(rows);
    }

    private void updatePlaceholder(Rows rows) {
        Live live = rows.owner;
        if (packets.rowCount() > 0) {
            return;
        }
        Node placeholder;
        if (!rows.filter.isBlank() && rows.complete && !live.running()) {
            placeholder = new EmptyState(Icon.FILTER, "No packets match this filter",
                    "Change the display filter, or clear it to see every packet.");
        } else if (!rows.filter.isBlank() && rows.complete) {
            placeholder = new EmptyState(Icon.FILTER, "No packets match this filter yet",
                    "Matching packets appear here as they arrive. Clear the filter to see every packet.");
        } else if (live.running()) {
            placeholder = new LoadingIndicator(live.live ? "Waiting for packets on " + live.source : "Reading " + live.source);
        } else {
            placeholder = emptyCapture(live);
        }
        Object kind = placeholder.getClass();
        Node existing = packets.table().getPlaceholder();
        if (existing == null || existing.getClass() != kind
                || (existing instanceof EmptyState e && placeholder instanceof EmptyState p && !e.headline().equals(p.headline()))) {
            packets.setPlaceholder(placeholder);
        }
    }

    private EmptyState emptyCapture(Live live) {
        if (!live.live) {
            return new EmptyState(Icon.PACKAGE, "This capture has no packets", "The file holds no packets.");
        }
        boolean disconnected = live.adapter != null && !live.adapter.up() && !live.adapter.loopback();
        if (!disconnected) {
            return new EmptyState(Icon.PACKAGE, "This capture has no packets",
                    "Nothing arrived on " + live.source + " while it ran.");
        }
        Optional<CaptureInterface> connected = connectedAlternative();
        EmptyState state = new EmptyState(Icon.WIFI_OFF, "This capture has no packets",
                live.source + " is not connected, so nothing could arrive."
                        + connected.map(other -> " " + other.name() + " carries this computer's network connection.")
                        .orElse(""));
        connected.ifPresent(other -> state.setPrimaryAction("Capture on " + other.name(), () -> {
            connection.setValue(other);
            requestStart();
        }));
        return state;
    }

    private void applyLive() {
        updateStatus();
        if (drawer.isOpen() && current != null && current.running()) {
            statistics.refresh();
        }
    }

    private void updateStatus() {
        Live live = current;
        if (live == null) {
            return;
        }
        StateMark.Kind kind;
        if (live.running()) {
            kind = StateMark.Kind.ACTIVE;
        } else if (live.live) {
            kind = StateMark.Kind.STOPPED;
        } else {
            kind = null;
        }
        if (kind != statusKind || statusMark.getChildren().isEmpty()) {
            statusKind = kind;
            statusMark.getChildren().setAll(kind == null ? Icons.of(Icon.FILE_TEXT) : StateMark.of(kind));
            updatePulse();
        }
        statusText.setText(CaptureText.status(live.source, live.live, live.running(), live.stopReason, live.count()));
        String dropped = CaptureText.dropped(live.stats);
        droppedText.setText(dropped.isEmpty() ? "" : "· " + dropped);
        droppedText.setGraphic(dropped.isEmpty() ? null : Icons.of(Icon.ALERT_TRIANGLE));
        statusText.setAccessibleText(statusText.getText() + (dropped.isEmpty() ? "" : ", " + dropped));
        updateControls();
    }

    private void updatePulse() {
        boolean run = shown && current != null && current.running() && !Motion.reduced();
        if (run) {
            if (pulse == null) {
                FadeTransition fade = new FadeTransition(Duration.millis(800), statusMark);
                fade.setFromValue(1);
                fade.setToValue(0.35);
                fade.setAutoReverse(true);
                fade.setCycleCount(Animation.INDEFINITE);
                pulse = fade;
            }
            if (pulse.getStatus() != Animation.Status.RUNNING) {
                pulse.play();
            }
        } else {
            if (pulse != null) {
                pulse.stop();
            }
            statusMark.setOpacity(1);
        }
    }

    private void updateScene() {
        statistics.setScenePlaying(shown && drawer.isOpen() && current != null && current.running() && current.live);
    }

    private void trafficTick(TrafficTick tick) {
        Live live = current;
        if (live != null && live.session != null && live.live && tick.sessionId().equals(live.session.id())) {
            statistics.tick(tick.flows());
        }
    }

    private void updateControls() {
        boolean running = running();
        boolean driver = availability != null && availability.available();
        Buttons.asStop(startStop, running, "Start capture", Icon.PLAY);
        if (running) {
            startStop.setText("Stop capture");
        }
        boolean canStart = driver && connection.getValue() != null && captureFilterState.isEmpty();
        startStop.setDisable(starting || stopping || (!running && !canStart));
        start.startButton().setDisable(starting || !canStart);
        connection.setDisable(running || !driver);
        toolbarFilter.setDisable(running || !driver);
        open.setDisable(starting);
        save.setDisable(current == null || current.session == null || current.count() == 0);
        PacketSummary selected = current == null ? null : packets.selectedSummary();
        followStream.setDisable(selected == null || !CaptureText.followable(selected));
        filterBar.setDisable(current == null);
        boolean showFilterProblem = !running && captureFilterState.isPresent();
        captureFilterProblem.setVisible(showFilterProblem);
        captureFilterProblem.setManaged(showFilterProblem);
    }

    private boolean running() {
        return current != null && current.running();
    }

    // Selection and detail ------------------------------------------------------------------------

    private void packetSelected(int packetIndex) {
        updateControls();
        if (packetIndex < 0) {
            if (pendingReselect < 0) {
                detail.clear();
                detailIndex = -1;
            }
            return;
        }
        loadDetail(packetIndex);
    }

    private record Loaded(PacketDetail detail, byte[] bytes) {
    }

    private void loadDetail(int packetIndex) {
        Live live = current;
        if (live == null || live.session == null) {
            return;
        }
        if (packetIndex == detailIndex && detail.detail() != null) {
            return;
        }
        detailIndex = packetIndex;
        int generation = ++detailGeneration;
        if (detailLoad != null) {
            detailLoad.close();
        }
        PacketStore store = live.session.packets();
        long first = packets.firstNanos();
        detailLoad = work.compute(() -> new Loaded(store.detail(packetIndex), store.bytes(packetIndex)), loaded -> {
            if (generation == detailGeneration && live == current) {
                detail.show(loaded.detail(), loaded.bytes(), first);
            }
        });
    }

    private void followSelected() {
        Live live = current;
        int index = packets.selectedPacket();
        if (live == null || live.session == null || index < 0) {
            return;
        }
        CaptureAnalysis analysis = live.session.analysis();
        work.run(() -> FollowStreamDialog.Prepared.of(analysis.followStream(index, FollowStreamDialog.MAX_BYTES)),
                prepared -> {
                    if (live != current) {
                        return;
                    }
                    if (streamDialog != null) {
                        streamDialog.close();
                    }
                    streamDialog = new FollowStreamDialog(prepared, () -> work.run(() -> analysis.streamFilter(index),
                            filter -> {
                                if (live == current) {
                                    applyFilterText(filter);
                                }
                            }));
                    streamDialog.show(ui.dialogs());
                });
    }

    // For shots and tests -------------------------------------------------------------------------

    boolean setupLoaded() {
        return availability != null;
    }

    boolean driverAvailable() {
        return availability != null && availability.available();
    }

    boolean hasSession() {
        return current != null;
    }

    boolean capturing() {
        return running();
    }

    boolean sessionStopped() {
        return current != null && current.stopped && current.stopHandled;
    }

    boolean unsaved() {
        return current != null && current.unsaved();
    }

    /** Starts on the selected connection without asking. */
    void startNow() {
        CaptureInterface adapter = connection.getValue();
        if (adapter != null && !running()) {
            startOn(adapter, toolbarFilter.getText() == null ? "" : toolbarFilter.getText().trim());
        }
    }

    void openNow(Path file) {
        openPath(file);
    }

    void stopNow() {
        requestStop();
    }

    int rowCount() {
        return packets.rowCount();
    }

    String appliedFilter() {
        return appliedFilter;
    }

    /** Selects the first row whose packet passes {@code test}, as the user would; false when none does. */
    boolean selectFirst(Predicate<PacketSummary> test) {
        for (int row = 0; row < packets.rowCount(); row++) {
            if (test.test(packets.summary(row))) {
                packets.selectRow(row);
                packets.table().requestFocus();
                return true;
            }
        }
        return false;
    }

    int selectedPacket() {
        return packets.selectedPacket();
    }

    boolean detailShown() {
        return detail.detail() != null && detailIndex == packets.selectedPacket();
    }

    boolean selectField(Predicate<PacketField> test) {
        return detail.selectField(test);
    }

    void typeDisplayFilter(String text) {
        filterBar.field().requestFocus();
        filterBar.setText(text);
    }

    void openStatistics(StatisticsPanel.Tab tab) {
        statistics.setTab(tab);
        drawer.setOpen(true);
    }

    boolean statisticsLoaded() {
        return statistics.loaded();
    }

    void followStreamNow() {
        followSelected();
    }

    boolean streamShowing() {
        return streamDialog != null && streamDialog.showing();
    }

    PacketTable packetTable() {
        return packets;
    }

    FilterBar filterBar() {
        return filterBar;
    }

    DetailPane detailPane() {
        return detail;
    }

    StartPage startPage() {
        return start;
    }

    Button startStopButton() {
        return startStop;
    }

    // Flows ---------------------------------------------------------------------------------------

    private FlowsPane flowsPane() {
        if (flows == null) {
            flows = new FlowsPane(work, ui.app().inventory(), ui.app().network());
        }
        return flows;
    }

    private void showMode(Mode now) {
        if (now == Mode.FLOWS) {
            mainArea.getChildren().setAll(flowsPane().node());
            flowsPane().setShown(true);
        } else {
            mainArea.getChildren().setAll((Node) mainArea.getUserData());
            flowsPane().setShown(false);
        }
    }

    /** For tests and snapshots. */
    void showFlows() {
        mode.setValue(Mode.FLOWS);
    }

    FlowsPane flowsForTest() {
        return flowsPane();
    }
}
