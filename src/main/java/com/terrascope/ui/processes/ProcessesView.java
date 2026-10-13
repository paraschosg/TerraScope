package com.terrascope.ui.processes;

import com.terrascope.core.Fx;
import com.terrascope.model.process.NetConnection;
import com.terrascope.model.process.ProcessDetails;
import com.terrascope.model.process.ProcessFinding;
import com.terrascope.model.process.ProcessInfo;
import com.terrascope.model.process.ProcessSnapshot;
import com.terrascope.model.process.SignatureCheck;
import com.terrascope.model.system.SystemUnits;
import com.terrascope.service.ProcessException;
import com.terrascope.service.ProcessService;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.Card;
import com.terrascope.ui.kit.DialogBox;
import com.terrascope.ui.kit.Drawer;
import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Icons;
import com.terrascope.ui.kit.Problem;
import com.terrascope.ui.kit.SegmentedControl;
import com.terrascope.ui.kit.StatePane;
import com.terrascope.ui.kit.Switch;
import com.terrascope.ui.kit.Tables;
import com.terrascope.ui.kit.Tips;
import com.terrascope.ui.kit.Toolbars;
import com.terrascope.ui.kit.UiWork;
import com.terrascope.ui.shell.Command;
import com.terrascope.ui.shell.CommandTarget;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.SortedList;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Processes: every process with its processor, memory, I/O, GPU and network use, searchable and
 * groupable by program; an Analysis card with what stands out (sustained load, memory that keeps
 * growing, programs in temporary folders, programs open to the network …); a detail drawer with the
 * executable, its signature and its connections; and End process after a confirmation. The
 * Performance tab charts the whole computer. Sampling runs only while the screen is shown.
 */
public final class ProcessesView implements View, CommandTarget {

    enum Tab {
        PROCESSES("Processes"), PERFORMANCE("Performance");

        final String label;

        Tab(String label) {
            this.label = label;
        }
    }

    static final double DRAWER_WIDTH = 360;
    static final int COLLAPSED_FINDINGS = 2;
    static final Duration DETAILS_REFRESH = Duration.ofSeconds(5);

    private final UiContext ui;
    private final ProcessService service;
    private final ZoneId zone;
    private final UiWork.Scope work;
    private final BorderPane root = new BorderPane();
    private final StatePane body = new StatePane();
    private final SegmentedControl<Tab> tabs = new SegmentedControl<>(List.of(Tab.values()), t -> t.label, Tab.PROCESSES);
    private final TextField search = new TextField();
    private final Switch grouped = new Switch(false);
    private final Label summary = new Label();
    private final Button pause = Buttons.ghost("Pause");
    private final Button end = Buttons.danger("End process");
    private final Card analysis = new Card("Analysis");
    private final Button allFindings = Buttons.ghost("");
    private final VBox findingRows = new VBox(8);
    private final TableView<ProcessRows.Row> table = Tables.dense(new TableView<>());
    private final ObservableList<ProcessRows.Row> rows = FXCollections.observableArrayList();
    private final Drawer drawer = new Drawer(Side.RIGHT, DRAWER_WIDTH, "", null);
    private final VBox detail = new VBox(16);
    private final PerformancePane performance = new PerformancePane();
    private final StackPane pages = new StackPane();
    private final VBox processesPage;

    private ProcessService.Monitor monitor;
    private UiWork.Handle starting;
    private ProcessSnapshot snapshot;
    private String selectedKey;
    private ProcessDetails details;
    private String detailsKey;
    private java.time.Instant detailsAt;
    private SignatureCheck signature;
    private String signaturePath;
    private boolean showAllFindings;
    private boolean paused;
    private boolean shown;
    private boolean syncing;
    private boolean disposed;

    public ProcessesView(UiContext ui) {
        this.ui = Objects.requireNonNull(ui);
        this.service = ui.app().processes();
        this.zone = ui.clock().getZone();
        this.work = new UiWork.Scope(ui.toasts());

        tabs.setAccessibleText("Processes or performance");
        tabs.valueProperty().addListener((o, was, now) -> showTab(now));
        search.setPromptText("Search name, path, user or PID");
        search.setAccessibleText("Search processes");
        search.setPrefWidth(280);
        search.setMinWidth(140);
        search.textProperty().addListener((o, was, now) -> refreshRows());
        search.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ESCAPE && !search.getText().isEmpty()) {
                search.clear();
                e.consume();
            }
        });
        Label groupedLabel = new Label("Group by program");
        groupedLabel.setMinWidth(Region.USE_PREF_SIZE);
        groupedLabel.setLabelFor(grouped);
        grouped.setAccessibleText("Group by program");
        grouped.setMinWidth(Region.USE_PREF_SIZE);
        grouped.selectedProperty().addListener((o, was, on) -> refreshRows());
        summary.getStyleClass().add("ts-caption");
        summary.setMinWidth(0);
        pause.setOnAction(e -> togglePause());
        Tips.install(pause, "Stop updating so the numbers hold still");
        Buttons.withIcon(end, Icon.X);
        end.setOnAction(e -> confirmEnd());
        end.setDisable(true);
        Tips.install(end, "End the selected process at once");
        HBox toolbar = Toolbars.ruledBar(tabs, Toolbars.separator(), search, groupedLabel, grouped, Toolbars.spacer(),
                summary, Toolbars.separator(), pause, end);

        allFindings.setOnAction(e -> {
            showAllFindings = !showAllFindings;
            showFindings();
        });
        analysis.setActions(allFindings);
        analysis.setContent(findingRows);
        analysis.getStyleClass().add("ts-processes-analysis");

        buildTable();
        VBox.setVgrow(table, Priority.ALWAYS);
        VBox tableBox = new VBox(table);
        tableBox.setMinSize(0, 0);
        HBox.setHgrow(tableBox, Priority.ALWAYS);
        ScrollPane detailScroll = new ScrollPane(detail);
        detailScroll.setFitToWidth(true);
        detailScroll.getStyleClass().add("ts-processes-detail-scroll");
        detail.getStyleClass().add("ts-processes-detail");
        drawer.setContent(detailScroll);
        drawer.openProperty().addListener((o, was, open) -> {
            if (!open && selectedKey != null && !syncing) {
                select(null);
            }
        });
        HBox withDrawer = new HBox(tableBox, drawer);
        withDrawer.setMinSize(0, 0);
        VBox.setVgrow(withDrawer, Priority.ALWAYS);
        VBox analysisHost = new VBox(analysis);
        analysisHost.getStyleClass().add("ts-processes-analysis-host");
        analysisHost.setMinHeight(Region.USE_PREF_SIZE);
        processesPage = new VBox(analysisHost, withDrawer);
        processesPage.setMinSize(0, 0);
        pages.getChildren().setAll(processesPage);
        body.setContent(pages);

        root.setTop(toolbar);
        root.setCenter(body);
        root.getStyleClass().add("ts-processes");
        root.getStylesheets().add(Objects.requireNonNull(ProcessesView.class.getResource("processes.css")).toExternalForm());
        root.setMinSize(0, 0);
        body.showLoading(ProcessWords.STARTING);
    }

    @Override
    public String id() {
        return ViewIds.PROCESSES;
    }

    @Override
    public String title() {
        return "Processes";
    }

    @Override
    public Node node() {
        return root;
    }

    @Override
    public void onShown() {
        shown = true;
        if (!paused) {
            startMonitor();
        }
    }

    @Override
    public void onHidden() {
        shown = false;
        stopMonitor();
    }

    @Override
    public boolean handle(Command command) {
        if (command == Command.CLOSE) {
            if (selectedKey != null) {
                select(null);
                return true;
            }
            if (!search.getText().isEmpty()) {
                search.clear();
                return true;
            }
        }
        return false;
    }

    @Override
    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        stopMonitor();
        work.close();
    }

    // Sampling ------------------------------------------------------------------------------------

    private void startMonitor() {
        if (monitor != null || (starting != null && !starting.done()) || disposed) {
            return;
        }
        if (!service.availability().available() && snapshot == null) {
            var a = service.availability();
            body.showEmpty(new EmptyState(Icon.ALERT_CIRCLE, a.title(), a.reason() + " " + a.advice()));
            return;
        }
        starting = work.run(() -> service.monitor(new ProcessService.Listener() {
            @Override
            public void snapshot(ProcessSnapshot s) {
                Fx.run(() -> apply(s));
            }

            @Override
            public void failed(ProcessException problem) {
                Fx.run(() -> {
                    monitor = null;
                    UiWork.toast(ui.toasts(), Problem.of(problem));
                });
            }
        }), opened -> {
            if (disposed || !shown || paused) {
                opened.close();
            } else {
                monitor = opened;
            }
        }, problem -> {
            if (snapshot == null) {
                body.showError(problem, this::startMonitor);
            } else {
                UiWork.toast(ui.toasts(), problem);
            }
        });
    }

    private void stopMonitor() {
        if (starting != null) {
            starting.close();
            starting = null;
        }
        if (monitor != null) {
            ProcessService.Monitor closing = monitor;
            monitor = null;
            Thread.ofVirtual().start(closing::close);
        }
    }

    private void togglePause() {
        paused = !paused;
        pause.setText(paused ? "Resume" : "Pause");
        if (paused) {
            stopMonitor();
            summary.setText(summary.getText() + " · paused");
        } else if (shown) {
            startMonitor();
        }
    }

    // Snapshots -----------------------------------------------------------------------------------

    void apply(ProcessSnapshot s) {
        if (disposed || paused) {
            return;
        }
        boolean first = snapshot == null;
        snapshot = s;
        if (first) {
            body.showContent();
        }
        var p = s.performance();
        summary.setText(Formats.plural(s.processes().size(), "process", "processes") + " · processor "
                + ProcessWords.cpu(p.cpu()) + " · memory " + Formats.percent(p.memoryFraction()));
        performance.push(p);
        refreshRows();
        showFindings();
        if (selectedKey != null) {
            showDetail(false);
        }
    }

    private void refreshRows() {
        if (snapshot == null) {
            return;
        }
        syncing = true;
        try {
            List<ProcessRows.Row> fresh = ProcessRows.rows(snapshot.processes(), grouped.isSelected(), search.getText());
            rows.setAll(fresh);
            if (selectedKey != null) {
                ProcessRows.Row again = rows.stream().filter(r -> r.key().equals(selectedKey)).findFirst()
                        .or(() -> rows.stream().filter(r -> r.members().stream().anyMatch(m -> m.key().equals(selectedKey)))
                                .findFirst())
                        .orElse(null);
                if (again == null) {
                    selectedKey = null;
                    table.getSelectionModel().clearSelection();
                    drawer.setOpen(false);
                } else {
                    selectedKey = again.key();
                    table.getSelectionModel().select(again);
                }
            }
            if (rows.isEmpty()) {
                Tables.placeholder(table, new EmptyState(Icon.SEARCH, "No process matches “" + search.getText().strip() + "”",
                        "Search by program name, file path, user or process id."));
            }
        } finally {
            syncing = false;
        }
        end.setDisable(selectedRow() == null);
    }

    private void buildTable() {
        table.getStyleClass().add("ts-processes-table");
        TableColumn<ProcessRows.Row, ProcessRows.Row> name = Tables.graphic("Name", r -> r, this::nameCell, 300);
        name.setComparator(Comparator.comparing(r -> r.name().toLowerCase(java.util.Locale.ROOT)));
        TableColumn<ProcessRows.Row, String> pid = Tables.mono("PID", r -> r.group() ? "×" + r.count() : Long.toString(r.pid()), 7);
        pid.setComparator(Comparator.comparingLong(text -> parsePid(text)));
        TableColumn<ProcessRows.Row, String> user = Tables.text("User", r -> ProcessWords.user(r.user()), 110);
        TableColumn<ProcessRows.Row, Number> cpu = Tables.numeric("CPU", r -> r.cpu(), n -> ProcessWords.cpu(n.doubleValue()), 7);
        TableColumn<ProcessRows.Row, Number> memory = Tables.numeric("Memory", r -> r.memory(), n -> SystemUnits.bytes(n.longValue()), 9);
        TableColumn<ProcessRows.Row, Number> io = Tables.numeric("I/O", r -> r.io(), n -> ProcessWords.rate(n.longValue()), 10);
        TableColumn<ProcessRows.Row, Number> gpu = Tables.numeric("GPU", r -> r.gpu(), n -> ProcessWords.gpu(n.doubleValue()), 6);
        TableColumn<ProcessRows.Row, String> net = Tables.text("Network", r -> ProcessWords.network(r.connections(), r.listening()), 100);
        net.setComparator(Comparator.comparingInt(text -> text.isEmpty() ? 0 : Integer.parseInt(text.split(" ")[0])));
        TableColumn<ProcessRows.Row, Number> threads = Tables.number("Threads", ProcessRows.Row::threads, 6);
        TableColumn<ProcessRows.Row, Number> handles = Tables.number("Handles", ProcessRows.Row::handles, 7);
        table.getColumns().setAll(List.of(name, pid, user, cpu, memory, io, gpu, net, threads, handles));
        cpu.setSortType(TableColumn.SortType.DESCENDING);
        table.getSortOrder().setAll(List.of(cpu));
        SortedList<ProcessRows.Row> sorted = new SortedList<>(rows);
        sorted.comparatorProperty().bind(table.comparatorProperty());
        table.setItems(sorted);
        table.setAccessibleText("Processes");
        table.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> {
            if (syncing) {
                return;
            }
            select(now == null ? null : now.key());
        });
    }

    private static long parsePid(String text) {
        try {
            return text.startsWith("×") ? -Long.parseLong(text.substring(1)) : Long.parseLong(text);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private Node nameCell(ProcessRows.Row row) {
        Label name = new Label(row.name());
        name.getStyleClass().add("ts-body");
        name.setMinWidth(0);
        HBox box = new HBox(8, name);
        box.setAlignment(Pos.CENTER_LEFT);
        if (!row.name().equalsIgnoreCase(row.exe())) {
            Label exe = new Label(row.exe());
            exe.getStyleClass().add("ts-caption");
            exe.setMinWidth(0);
            box.getChildren().add(exe);
        }
        if (row.first().self()) {
            Label self = new Label("TerraScope");
            self.getStyleClass().addAll("ts-chip", "ts-processes-self");
            box.getChildren().add(self);
        }
        return box;
    }

    // Findings ------------------------------------------------------------------------------------

    private void showFindings() {
        findingRows.getChildren().clear();
        List<ProcessFinding> findings = snapshot == null ? List.of() : snapshot.findings();
        analysis.setTitle(findings.isEmpty() ? "Analysis" : "Analysis · " + Formats.plural(findings.size(), "finding", "findings"));
        if (findings.isEmpty()) {
            Label calm = new Label("Nothing stands out right now. TerraScope keeps watching processor, memory, disk and "
                    + "network use while this screen is open.");
            calm.getStyleClass().add("ts-caption");
            calm.setWrapText(true);
            findingRows.getChildren().add(calm);
            allFindings.setVisible(false);
            return;
        }
        int limit = showAllFindings ? findings.size() : Math.min(COLLAPSED_FINDINGS, findings.size());
        for (int i = 0; i < limit; i++) {
            findingRows.getChildren().add(findingRow(findings.get(i)));
        }
        allFindings.setVisible(findings.size() > COLLAPSED_FINDINGS);
        allFindings.setText(showAllFindings ? "Show fewer" : "Show all " + findings.size());
    }

    private Node findingRow(ProcessFinding f) {
        Node icon = Icons.of(f.level() == ProcessFinding.Level.WARNING ? Icon.ALERT_TRIANGLE : Icon.INFO, 16);
        icon.getStyleClass().add(f.level() == ProcessFinding.Level.WARNING ? "ts-processes-warning" : "ts-processes-info");
        Label title = new Label(f.title());
        title.getStyleClass().add("ts-body-strong");
        title.setWrapText(true);
        Label detail = new Label(f.detail() + (f.advice().isEmpty() ? "" : " " + f.advice()));
        detail.getStyleClass().add("ts-caption");
        detail.setWrapText(true);
        VBox words = new VBox(2, title, detail);
        words.setMinWidth(0);
        HBox.setHgrow(words, Priority.ALWAYS);
        HBox row = new HBox(10, icon, words);
        row.setAlignment(Pos.TOP_LEFT);
        row.getStyleClass().add("ts-processes-finding");
        if (f.pid() > 0 && snapshot != null && snapshot.process(f.pid()).isPresent()) {
            Hyperlink show = new Hyperlink("Show");
            show.setMinWidth(Region.USE_PREF_SIZE);
            show.setAccessibleText("Show " + f.processName());
            show.setOnAction(e -> showProcess(f.pid()));
            row.getChildren().add(show);
        }
        row.setAccessibleText((f.level() == ProcessFinding.Level.WARNING ? "Warning: " : "") + f.title());
        return row;
    }

    private void showProcess(long pid) {
        if (snapshot == null) {
            return;
        }
        tabs.setValue(Tab.PROCESSES);
        search.clear();
        snapshot.process(pid).ifPresent(p -> {
            if (grouped.isSelected()) {
                grouped.setSelected(false);
            }
            select(p.key());
            rows.stream().filter(r -> r.key().equals(p.key())).findFirst().ifPresent(r -> {
                syncing = true;
                table.getSelectionModel().select(r);
                table.scrollTo(r);
                syncing = false;
            });
        });
    }

    // Selection and detail ------------------------------------------------------------------------

    void select(String key) {
        selectedKey = key;
        if (key == null) {
            syncing = true;
            table.getSelectionModel().clearSelection();
            drawer.setOpen(false);
            syncing = false;
            end.setDisable(true);
            return;
        }
        end.setDisable(false);
        signature = null;
        details = null;
        detailsKey = null;
        showDetail(true);
        syncing = true;
        drawer.setOpen(true);
        syncing = false;
    }

    private ProcessRows.Row selectedRow() {
        if (selectedKey == null) {
            return null;
        }
        return rows.stream().filter(r -> r.key().equals(selectedKey)).findFirst().orElse(null);
    }

    private void showDetail(boolean fresh) {
        ProcessRows.Row row = selectedRow();
        if (row == null) {
            return;
        }
        ProcessInfo p = row.first();
        drawer.setTitle(row.name());
        detail.getChildren().clear();

        Label exe = new Label(row.group() ? row.count() + " processes of " + p.name() : p.name() + " · process " + p.pid());
        exe.getStyleClass().add("ts-caption");
        detail.getChildren().add(exe);

        GridPane now = new GridPane();
        now.setHgap(24);
        now.setVgap(8);
        figure(now, 0, 0, "CPU", ProcessWords.cpu(row.cpu()));
        figure(now, 1, 0, "Memory", SystemUnits.bytes(row.memory()));
        figure(now, 0, 1, "I/O", ProcessWords.rate(row.io()));
        figure(now, 1, 1, "GPU", ProcessWords.gpu(row.gpu()));
        figure(now, 0, 2, "Threads", Formats.count(row.threads()));
        figure(now, 1, 2, "Handles", Formats.count(row.handles()));
        detail.getChildren().add(now);

        if (row.group()) {
            detail.getChildren().add(section("Processes"));
            VBox list = new VBox(4);
            row.members().stream().sorted(Comparator.comparingDouble(ProcessInfo::cpu).reversed()).limit(30).forEach(m -> {
                Hyperlink link = new Hyperlink(m.pid() + "   " + ProcessWords.cpu(m.cpu()) + "   " + SystemUnits.bytes(m.memoryBytes()));
                link.getStyleClass().add("ts-mono");
                link.setOnAction(e -> showProcess(m.pid()));
                list.getChildren().add(link);
            });
            detail.getChildren().add(list);
        } else {
            detail.getChildren().add(section("Process"));
            detail.getChildren().add(pairs(List.of(
                    new String[]{"Started", p.started().equals(java.time.Instant.EPOCH) ? "With Windows"
                            : Formats.dateTime(p.started(), zone)},
                    new String[]{"Processor time", SystemUnits.duration(p.cpuTime()) + (p.cpuTime().toSeconds() < 60
                            ? " (" + p.cpuTime().toMillis() / 1000.0 + " s)" : "")},
                    new String[]{"Working set", SystemUnits.bytes(p.workingSetBytes())},
                    new String[]{"Committed", SystemUnits.bytes(p.committedBytes())},
                    new String[]{"User", p.user().isEmpty() ? "Not shown by Windows" : p.user()},
                    new String[]{"Parent", parentText(p)})));
        }

        detail.getChildren().add(section("Program file"));
        boolean refetch = details == null || !Objects.equals(detailsKey, p.key()) || detailsAt == null
                || Duration.between(detailsAt, java.time.Instant.now()).compareTo(DETAILS_REFRESH) >= 0;
        List<String[]> file = new ArrayList<>();
        file.add(new String[]{"Path", p.path().isEmpty() ? "Windows does not show it to TerraScope (a system or protected process)" : p.path()});
        if (details != null && Objects.equals(detailsKey, p.key())) {
            if (!details.company().isEmpty()) {
                file.add(new String[]{"Company", details.company()});
            }
            if (!details.product().isEmpty()) {
                file.add(new String[]{"Product", details.product()});
            }
            if (!details.version().isEmpty()) {
                file.add(new String[]{"Version", details.version()});
            }
        }
        if (signature != null && p.path().equals(signaturePath)) {
            file.add(new String[]{"Signature", signature.text()});
        }
        detail.getChildren().add(pairs(file));
        HBox fileActions = new HBox(8);
        if (!p.path().isEmpty()) {
            if (signature == null || !p.path().equals(signaturePath)) {
                Button check = Buttons.secondary("Check signature");
                check.setOnAction(e -> checkSignature(p.path(), check));
                fileActions.getChildren().add(check);
            }
            Button explorer = Buttons.withIcon(Buttons.ghost("Show in Explorer"), Icon.FOLDER);
            explorer.setOnAction(e -> work.run(() -> service.showInExplorer(p.path()), () -> {
            }));
            fileActions.getChildren().add(explorer);
        }
        detail.getChildren().add(fileActions);

        if (!row.group()) {
            detail.getChildren().add(section("Network"));
            if (details != null && Objects.equals(detailsKey, p.key())) {
                detail.getChildren().add(connections(details.connections()));
            } else {
                Label loading = new Label("Reading its connections…");
                loading.getStyleClass().add("ts-caption");
                detail.getChildren().add(loading);
            }
        }

        List<ProcessFinding> about = snapshot == null ? List.of() : snapshot.findings().stream()
                .filter(f -> row.members().stream().anyMatch(m -> m.pid() == f.pid())).toList();
        if (!about.isEmpty()) {
            detail.getChildren().add(section("Analysis"));
            for (ProcessFinding f : about) {
                detail.getChildren().add(findingRow(f));
            }
        }

        Button endButton = Buttons.withIcon(Buttons.danger(row.group() ? "End all " + row.count() : "End process"), Icon.X);
        endButton.setOnAction(e -> confirmEnd());
        detail.getChildren().add(endButton);

        if (!row.group() && refetch && (fresh || details != null || detailsKey == null)) {
            fetchDetails(p);
        }
    }

    private void fetchDetails(ProcessInfo p) {
        detailsAt = java.time.Instant.now();
        String key = p.key();
        work.run(() -> service.details(p.pid(), p.started()), found -> {
            if (Objects.equals(selectedKey, key) || selectedRow() != null && selectedRow().first().key().equals(key)) {
                details = found;
                detailsKey = key;
                showDetail(false);
            }
        }, problem -> {
            details = new ProcessDetails("", "", "", List.of());
            detailsKey = key;
        });
    }

    private void checkSignature(String path, Button button) {
        button.setDisable(true);
        button.setText("Checking…");
        work.run(() -> service.signature(path), result -> {
            signature = result;
            signaturePath = path;
            showDetail(false);
        }, problem -> {
            button.setDisable(false);
            button.setText("Check signature");
            UiWork.toast(ui.toasts(), problem);
        });
    }

    private String parentText(ProcessInfo p) {
        if (p.parentPid() == 0) {
            return "None";
        }
        return snapshot == null ? Long.toString(p.parentPid()) : snapshot.process(p.parentPid())
                .map(parent -> parent.displayName() + " (" + parent.pid() + ")")
                .orElse(p.parentPid() + " (has exited)");
    }

    private Node connections(List<NetConnection> list) {
        if (list.isEmpty()) {
            Label none = new Label("No network connections or open ports.");
            none.getStyleClass().add("ts-caption");
            return none;
        }
        VBox box = new VBox(8);
        box.getStyleClass().add("ts-processes-connections");
        for (NetConnection c : list.stream().limit(40).toList()) {
            String where = c.listening() ? Formats.endpoint(c.localAddress(), c.localPort())
                    : Formats.endpoint(c.localAddress(), c.localPort()) + " → " + Formats.endpoint(c.remoteAddress(), c.remotePort());
            Label endpoints = new Label(where);
            endpoints.getStyleClass().add("ts-mono");
            endpoints.setWrapText(true);
            endpoints.setMinWidth(0);
            String state = c.listening() ? (c.everyNetwork() ? c.state() + " · every network"
                    : c.loopback() ? c.state() + " · this computer only" : c.state()) : c.state();
            Label kind = new Label(c.protocol() + " · " + state);
            kind.getStyleClass().add("ts-caption");
            box.getChildren().add(new VBox(1, endpoints, kind));
        }
        if (list.size() > 40) {
            Label more = new Label("and " + (list.size() - 40) + " more");
            more.getStyleClass().add("ts-caption");
            box.getChildren().add(more);
        }
        return box;
    }

    private static Label section(String text) {
        Label label = new Label(text.toUpperCase(java.util.Locale.ROOT));
        label.getStyleClass().add("ts-label");
        return label;
    }

    private static void figure(GridPane grid, int column, int row, String label, String value) {
        Label l = new Label(label);
        l.getStyleClass().add("ts-caption");
        Label v = new Label(value);
        v.getStyleClass().add("ts-body-strong");
        grid.add(new VBox(2, l, v), column, row);
    }

    private static Node pairs(List<String[]> pairs) {
        GridPane grid = new GridPane();
        grid.setHgap(12);
        grid.setVgap(6);
        int row = 0;
        for (String[] pair : pairs) {
            Label label = new Label(pair[0]);
            label.getStyleClass().add("ts-secondary");
            label.setMinWidth(Region.USE_PREF_SIZE);
            Label value = new Label(pair[1]);
            value.getStyleClass().add("ts-body");
            value.setWrapText(true);
            value.setMinWidth(0);
            grid.add(label, 0, row);
            grid.add(value, 1, row);
            row++;
        }
        return grid;
    }

    // Ending --------------------------------------------------------------------------------------

    private void confirmEnd() {
        ProcessRows.Row row = selectedRow();
        if (row == null) {
            return;
        }
        List<ProcessInfo> targets = row.members();
        String what = row.group() ? "all " + row.count() + " processes of " + row.name() : row.name();
        DialogBox box = new DialogBox("End " + what + "?")
                .text(ProcessWords.END_EXPLAIN)
                .text(row.group() ? "Ending them all closes every window of the program."
                        : ProcessWords.identity(row.first()) + ".");
        box.cancel("Cancel");
        box.confirmDanger(row.group() ? "End all " + row.count() : "End process", () -> end(targets, row.name()));
        box.show(ui.dialogs(), true);
    }

    private void end(List<ProcessInfo> targets, String name) {
        work.run(() -> {
            ProcessException first = null;
            int ended = 0;
            for (ProcessInfo p : targets) {
                try {
                    service.end(p.pid(), p.started());
                    ended++;
                } catch (ProcessException e) {
                    if (e.kind() != ProcessException.Kind.GONE && first == null) {
                        first = e;
                    }
                }
            }
            if (ended == 0 && first != null) {
                throw first;
            }
            return ended;
        }, ended -> {
            ui.toasts().success(targets.size() == 1 ? "Ended " + name : "Ended " + ended + " of " + targets.size()
                    + " processes of " + name);
            select(null);
        });
    }

    // Tabs ----------------------------------------------------------------------------------------

    private void showTab(Tab tab) {
        pages.getChildren().setAll(tab == Tab.PERFORMANCE ? performance : processesPage);
        search.setDisable(tab == Tab.PERFORMANCE);
        grouped.setDisable(tab == Tab.PERFORMANCE);
        end.setVisible(tab == Tab.PROCESSES);
    }

    // For tests -----------------------------------------------------------------------------------

    boolean loaded() {
        return snapshot != null;
    }

    ProcessSnapshot snapshot() {
        return snapshot;
    }

    StatePane body() {
        return body;
    }

    TableView<ProcessRows.Row> table() {
        return table;
    }

    PerformancePane performance() {
        return performance;
    }

    void search(String text) {
        search.setText(text);
    }

    void group(boolean on) {
        grouped.setSelected(on);
    }

    void tab(Tab tab) {
        tabs.setValue(tab);
    }

    void showAll(boolean all) {
        showAllFindings = all;
        showFindings();
    }

    int findingRowCount() {
        return (int) findingRows.getChildren().stream().filter(n -> n.getStyleClass().contains("ts-processes-finding")).count();
    }

    String selectedKey() {
        return selectedKey;
    }

    boolean drawerOpen() {
        return drawer.isOpen();
    }

    boolean paused() {
        return paused;
    }

    void pauseOrResume() {
        togglePause();
    }

    /** Every label text in the detail drawer, for assertions. */
    List<String> detailTexts() {
        List<String> out = new ArrayList<>();
        collect(detail, out);
        return out;
    }

    void selectPid(long pid) {
        showProcess(pid);
    }

    void endSelectedConfirmed() {
        ProcessRows.Row row = selectedRow();
        if (row != null) {
            end(row.members(), row.name());
        }
    }

    private static void collect(Node node, List<String> out) {
        if (node instanceof javafx.scene.control.Labeled labeled && labeled.getText() != null && !labeled.getText().isEmpty()) {
            out.add(labeled.getText());
        }
        if (node instanceof javafx.scene.Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                collect(child, out);
            }
        }
    }
}
