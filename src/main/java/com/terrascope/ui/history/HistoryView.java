package com.terrascope.ui.history;

import com.terrascope.core.Events.RecordsChanged;
import com.terrascope.core.Fx;
import com.terrascope.core.Subscription;
import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.capture.Talker;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.inventory.DeviceSighting;
import com.terrascope.model.scan.Finding;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.PortChange;
import com.terrascope.model.scan.ScanDiff;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.Chip;
import com.terrascope.ui.kit.DialogBox;
import com.terrascope.ui.kit.Drawer;
import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.FormField;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Glyph;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Icons;
import com.terrascope.ui.kit.LoadingIndicator;
import com.terrascope.ui.kit.SegmentedControl;
import com.terrascope.ui.kit.StateMark;
import com.terrascope.ui.kit.StatePane;
import com.terrascope.ui.kit.Tables;
import com.terrascope.ui.kit.Toolbars;
import com.terrascope.ui.kit.UiWork;
import com.terrascope.ui.shell.Command;
import com.terrascope.ui.shell.CommandTarget;
import com.terrascope.ui.shell.NavRequest;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import javafx.animation.PauseTransition;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Past scans, captures and the device inventory (DESIGN §F7): a segmented control and a search
 * field, a summary line with Export…, a standard table and a 340 px drawer for the selected
 * record. Search is debounced and runs off the JavaFX thread; matches are set in Semibold.
 */
public final class HistoryView implements View, CommandTarget {

    /** The three lists. */
    enum Kind {
        SCANS("Scans", "Search targets, addresses or services", "or search by target or address"),
        CAPTURES("Captures", "Search connection, filter or address", "or search by connection or address"),
        DEVICES("Devices", "Search name, address, MAC", "or search by address or MAC");

        final String label;
        final String prompt;
        final String hint;

        Kind(String label, String prompt, String hint) {
            this.label = label;
            this.prompt = prompt;
            this.hint = hint;
        }
    }

    static final int LIMIT = 500;
    static final double DRAWER_WIDTH = 340;
    static final Duration DEBOUNCE = Duration.millis(250);
    private static final int TIMELINE_LIMIT = 50;

    private record Pending(Kind kind, Predicate<Object> which, Runnable otherwise) {
    }

    private final UiContext ui;
    private final UiWork.Scope work;
    private final List<Subscription> subscriptions = new ArrayList<>();
    private final BorderPane root = new BorderPane();
    private final SegmentedControl<Kind> segments;
    private final TextField search = new TextField();
    private final Label summary = new Label();
    private final Button export = Buttons.withIcon(Buttons.secondary("Export…"), Icon.DOWNLOAD);
    private final TableView<ScanRecord> scanTable = Tables.standard(new TableView<>());
    private final TableView<CaptureRecord> captureTable = Tables.standard(new TableView<>());
    private final TableView<Device> deviceTable = Tables.standard(new TableView<>());
    private final StatePane body = new StatePane();
    private final Drawer drawer = new Drawer(Side.RIGHT, DRAWER_WIDTH, "", null);
    private final PauseTransition debounce = new PauseTransition(DEBOUNCE);
    private final Set<Kind> stale = EnumSet.allOf(Kind.class);
    private final Set<Kind> loaded = EnumSet.noneOf(Kind.class);

    private Kind kind = Kind.DEVICES;
    private String query = "";
    private int generation;
    private Pending pending;
    private UiWork.Handle loading;
    private UiWork.Handle detailWork;
    private Object detailRow;
    private long savedDeviceId = -1;
    private boolean syncing;
    private boolean quietSearch;
    private boolean shown;
    private boolean disposed;

    public HistoryView(UiContext ui) {
        this.ui = Objects.requireNonNull(ui);
        this.work = new UiWork.Scope(ui.toasts());

        segments = new SegmentedControl<>(List.of(Kind.values()), k -> k.label, kind);
        segments.setAccessibleText("Show scans, captures or devices");
        search.setPromptText(kind.prompt);
        search.setAccessibleText("Search");
        search.setMaxWidth(420);
        search.setPrefWidth(360);
        search.setMinWidth(160);
        HBox.setHgrow(search, Priority.ALWAYS);
        HBox first = new HBox(12, segments, search);
        first.setAlignment(Pos.CENTER_LEFT);
        summary.getStyleClass().add("ts-history-summary");
        summary.setMinWidth(0);
        export.setOnAction(e -> export());
        export.setDisable(true);
        HBox second = new HBox(8, summary, Toolbars.spacer(), export);
        second.setAlignment(Pos.CENTER_LEFT);
        VBox header = new VBox(12, first, second);
        header.getStyleClass().add("ts-history-header");

        buildScanTable();
        buildCaptureTable();
        buildDeviceTable();
        body.setContent(deviceTable);
        HBox.setHgrow(body, Priority.ALWAYS);
        body.setMinWidth(0);
        HBox center = new HBox(body, drawer);
        center.getStyleClass().add("ts-history-center");
        center.setMinSize(0, 0);
        root.setTop(header);
        root.setCenter(center);
        root.getStyleClass().add("ts-history");
        root.setMinSize(0, 0);
        root.getStylesheets().add(Objects.requireNonNull(HistoryView.class.getResource("history.css")).toExternalForm());

        segments.valueProperty().addListener((o, was, now) -> {
            kind = now;
            search.setPromptText(now.prompt);
            closeDetail();
            reload();
        });
        search.textProperty().addListener((o, was, now) -> {
            if (!quietSearch) {
                debounce.playFromStart();
            }
        });
        debounce.setOnFinished(e -> {
            String text = search.getText() == null ? "" : search.getText().strip();
            if (!text.equals(query)) {
                query = text;
                reload();
            }
        });
        drawer.openProperty().addListener((o, was, open) -> {
            if (!open && !syncing) {
                clearSelection();
                detailRow = null;
            }
        });

        subscriptions.add(ui.app().events().subscribe(RecordsChanged.class, Fx.on(this::recordsChanged)));
    }

    @Override
    public String id() {
        return ViewIds.HISTORY;
    }

    @Override
    public String title() {
        return "History & Devices";
    }

    @Override
    public Node node() {
        return root;
    }

    @Override
    public void onShown() {
        shown = true;
        if (stale.contains(kind) || !loaded.contains(kind)) {
            reload();
        }
    }

    @Override
    public void onHidden() {
        shown = false;
        debounce.stop();
    }

    @Override
    public void accept(NavRequest request) {
        switch (request) {
            case NavRequest.ShowScan show -> select(Kind.SCANS,
                    row -> ((ScanRecord) row).id() == show.scanId(), () -> openScan(show.scanId(), null));
            case NavRequest.ShowCapture show -> select(Kind.CAPTURES,
                    row -> ((CaptureRecord) row).id() == show.captureId(), () -> openCaptureById(show.captureId()));
            case NavRequest.ShowDevice show -> select(Kind.DEVICES,
                    row -> show.address().equals(((Device) row).address()),
                    () -> ui.toasts().info(show.address() + " is not among your devices."));
            default -> {
            }
        }
    }

    @Override
    public boolean handle(Command command) {
        if (command == Command.CLOSE && drawer.isOpen()) {
            closeDetail();
            return true;
        }
        return false;
    }

    @Override
    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        debounce.stop();
        work.close();
        subscriptions.forEach(Subscription::close);
        subscriptions.clear();
    }

    // Loading -----------------------------------------------------------------------------------

    private void recordsChanged(RecordsChanged changed) {
        switch (changed.kind()) {
            case SCANS -> stale.add(Kind.SCANS);
            case CAPTURES -> stale.add(Kind.CAPTURES);
            case DEVICES -> stale.add(Kind.DEVICES);
            case ALL -> stale.addAll(EnumSet.allOf(Kind.class));
            case ACTIVITY, WIFI -> {
                return;
            }
        }
        if (shown && stale.contains(kind)) {
            reload();
        }
    }

    private void reload() {
        if (disposed) {
            return;
        }
        int ticket = ++generation;
        Kind wanted = kind;
        String text = query;
        TableView<?> table = table(wanted);
        if (body.getContent() != table) {
            body.setContent(table);
        }
        if (!loaded.contains(wanted)) {
            body.showLoading("Loading " + wanted.label.toLowerCase(Locale.ROOT));
            summary.setText("");
        }
        stale.remove(wanted);
        if (loading != null) {
            loading.close();
        }
        loading = work.run(() -> fetch(wanted, text), rows -> {
            if (ticket == generation) {
                show(wanted, rows, text);
            }
        }, problem -> {
            if (ticket == generation) {
                summary.setText("");
                export.setDisable(true);
                body.showError(problem, this::reload);
            }
        });
    }

    private List<?> fetch(Kind wanted, String text) {
        return switch (wanted) {
            case SCANS -> ui.app().history().scans(text, LIMIT, 0);
            case CAPTURES -> ui.app().history().captures(LIMIT, 0).stream()
                    .filter(record -> HistoryText.matches(record, text)).toList();
            case DEVICES -> ui.app().inventory().devices(text);
        };
    }

    @SuppressWarnings("unchecked")
    private void show(Kind wanted, List<?> rows, String text) {
        loaded.add(wanted);
        body.showContent();
        TableView<Object> table = (TableView<Object>) table(wanted);
        Object before = table.getSelectionModel().getSelectedItem();
        syncing = true;
        try {
            table.getItems().setAll(rows);
            table.setPlaceholder(rows.isEmpty() && !text.isEmpty() ? noMatch(wanted, text) : emptyState());
            Object again = before == null ? null
                    : rows.stream().filter(row -> key(row).equals(key(before))).findFirst().orElse(null);
            if (again != null) {
                table.getSelectionModel().select(again);
            } else {
                table.getSelectionModel().clearSelection();
            }
            if (detailRow != null && keyKind(detailRow) == wanted) {
                if (again == null) {
                    if (before != null) {
                        drawer.setOpen(false);
                        detailRow = null;
                    }
                } else if (!again.equals(detailRow)) {
                    openDetail(again);
                }
            }
        } finally {
            syncing = false;
        }
        summary.setText(switch (wanted) {
            case SCANS -> HistoryText.scanSummary((List<ScanRecord>) rows);
            case CAPTURES -> HistoryText.captureSummary((List<CaptureRecord>) rows);
            case DEVICES -> DeviceStatus.summary((List<Device>) rows);
        });
        export.setDisable(rows.isEmpty());
        if (pending != null && pending.kind() == wanted) {
            Pending request = pending;
            pending = null;
            Object row = rows.stream().filter(request.which()).findFirst().orElse(null);
            if (row != null) {
                table.getSelectionModel().select(row);
                table.scrollTo(row);
            } else {
                request.otherwise().run();
            }
        }
    }

    private void select(Kind wanted, Predicate<Object> which, Runnable otherwise) {
        pending = new Pending(wanted, which, otherwise);
        debounce.stop();
        if (!query.isEmpty() || !search.getText().isEmpty()) {
            quietSearch = true;
            try {
                search.clear();
            } finally {
                quietSearch = false;
            }
            query = "";
            stale.add(wanted);
        }
        if (kind != wanted) {
            segments.setValue(wanted);
        } else if (stale.contains(wanted) || !loaded.contains(wanted) || (loading != null && !loading.done())) {
            reload();
        } else {
            Pending request = pending;
            pending = null;
            TableView<Object> table = currentTable();
            Object row = table.getItems().stream().filter(request.which()).findFirst().orElse(null);
            if (row != null) {
                table.getSelectionModel().select(row);
                table.scrollTo(row);
            } else {
                request.otherwise().run();
            }
        }
    }

    // Tables ------------------------------------------------------------------------------------

    private void buildScanTable() {
        scanTable.setAccessibleText("Scans");
        scanTable.getColumns().setAll(List.of(
                Tables.text("Started", s -> Formats.dateTime(s.startedAt(), ui.clock().getZone()), 150),
                highlighted("Targets", ScanRecord::targets, 0, 220),
                Tables.text("Profile", ScanRecord::profileName, 110),
                Tables.text("Engine", s -> s.engine() == null ? "" : s.engine().label(), 90),
                Tables.number("Devices up", ScanRecord::hostsUp, 6),
                Tables.number("Open ports", ScanRecord::openPorts, 6),
                Tables.number("Findings", ScanRecord::findings, 6),
                Tables.graphic("Result", s -> s,
                        s -> StateMark.label(HistoryText.scanMark(s.state()), HistoryText.scanWord(s.state())), 120)));
        follow(scanTable);
    }

    private void buildCaptureTable() {
        captureTable.setAccessibleText("Captures");
        captureTable.getColumns().setAll(List.of(
                Tables.text("Started", c -> Formats.dateTime(c.summary().startedAt(), ui.clock().getZone()), 150),
                highlighted("Source", c -> c.summary().sourceName(), 0, 200),
                highlighted("Filter", c -> blankToDash(c.summary().captureFilter()), 18, 0),
                Tables.number("Packets", c -> c.summary().packets(), 10),
                Tables.numeric("Size", c -> c.summary().bytes(), n -> Formats.bytes(n), 9),
                Tables.numeric("Duration", c -> c.summary().duration(), Formats::duration, 12),
                Tables.graphic("File", c -> c, c -> fileCell(c.summary()), 160)));
        follow(captureTable);
    }

    private void buildDeviceTable() {
        deviceTable.setAccessibleText("Devices");
        deviceTable.getColumns().setAll(List.of(
                highlighted("Device", Device::displayName, 0, 220),
                Tables.text("Type", d -> d.type().known() ? d.type().label() : "—", 150),
                highlighted("Address", Device::address, 15, 0),
                highlighted("MAC", d -> d.mac() == null ? "—" : Formats.mac(d.mac()), 17, 0),
                highlighted("Vendor", d -> d.vendor() == null ? "—" : d.vendor(), 0, 180),
                Tables.text("Seen", d -> Formats.seen(d.lastSeen(), ui.clock().instant(), ui.clock().getZone()), 90),
                Tables.graphic("Status", d -> d, d -> StateMark.label(DeviceStatus.mark(d), DeviceStatus.word(d)), 120)));
        follow(deviceTable);
    }

    /** A text column whose matches are set in Semibold; {@code monoChars > 0} makes it a mono column. */
    private <S> TableColumn<S, String> highlighted(String title, Function<S, String> value, int monoChars, double width) {
        TableColumn<S, String> column = new TableColumn<>(title.toUpperCase(Locale.ROOT));
        column.setReorderable(false);
        column.setCellValueFactory(f -> new javafx.beans.property.ReadOnlyObjectWrapper<>(value.apply(f.getValue())));
        boolean mono = monoChars > 0;
        if (mono) {
            column.getStyleClass().add("ts-mono");
            double w = Tables.columnWidth(title, monoChars);
            column.setPrefWidth(w);
            column.setMinWidth(w);
        } else {
            column.setPrefWidth(width);
        }
        column.setCellFactory(c -> Highlight.cell(() -> query, mono));
        return column;
    }

    private <S> void follow(TableView<S> table) {
        table.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> {
            if (syncing) {
                return;
            }
            if (now == null) {
                if (drawer.isOpen() && detailRow != null && keyKind(detailRow) == kind) {
                    syncing = true;
                    try {
                        drawer.setOpen(false);
                    } finally {
                        syncing = false;
                    }
                    detailRow = null;
                }
            } else {
                openDetail(now);
            }
        });
    }

    private Node fileCell(CaptureSummary summary) {
        if (summary.savedFile() == null) {
            Label none = new Label("Not saved");
            none.getStyleClass().add("ts-secondary");
            return none;
        }
        Label file = new Label(HistoryText.fileName(summary.savedFile()), Icons.of(Icon.FILE_TEXT));
        file.setMinWidth(0);
        return file;
    }

    private TableView<?> table(Kind which) {
        return switch (which) {
            case SCANS -> scanTable;
            case CAPTURES -> captureTable;
            case DEVICES -> deviceTable;
        };
    }

    @SuppressWarnings("unchecked")
    private TableView<Object> currentTable() {
        return (TableView<Object>) table(kind);
    }

    private void clearSelection() {
        syncing = true;
        try {
            scanTable.getSelectionModel().clearSelection();
            captureTable.getSelectionModel().clearSelection();
            deviceTable.getSelectionModel().clearSelection();
        } finally {
            syncing = false;
        }
    }

    private void closeDetail() {
        if (detailWork != null) {
            detailWork.close();
        }
        detailRow = null;
        drawer.setOpen(false);
        clearSelection();
    }

    private EmptyState emptyState() {
        EmptyState empty = new EmptyState(Icon.CLOCK, "Nothing here yet",
                "Every scan, capture and device is remembered here.");
        empty.setPrimaryAction("Scan my network", () -> ui.navigator().show(ViewIds.SCANNER));
        return empty;
    }

    private static EmptyState noMatch(Kind which, String text) {
        return new EmptyState(Icon.SEARCH, "Nothing matches “" + text + "”.",
                "Check the spelling, " + which.hint + ".");
    }

    private static String key(Object row) {
        return switch (row) {
            case ScanRecord s -> "scan:" + s.id();
            case CaptureRecord c -> "capture:" + c.id();
            case Device d -> "device:" + d.id();
            default -> String.valueOf(row);
        };
    }

    private static Kind keyKind(Object row) {
        return switch (row) {
            case ScanRecord s -> Kind.SCANS;
            case CaptureRecord c -> Kind.CAPTURES;
            case Device d -> Kind.DEVICES;
            case Long id -> Kind.SCANS;
            default -> null;
        };
    }

    // Export ------------------------------------------------------------------------------------

    private void export() {
        Window window = root.getScene() == null ? null : root.getScene().getWindow();
        if (window == null) {
            return;
        }
        Kind which = kind;
        List<Object> rows = List.copyOf(currentTable().getItems());
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Export " + which.label.toLowerCase(Locale.ROOT));
        chooser.setInitialFileName("terrascope-" + which.label.toLowerCase(Locale.ROOT) + ".csv");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV file", "*.csv"));
        File file = chooser.showSaveDialog(window);
        if (file == null) {
            return;
        }
        work.run(() -> {
            String csv = csv(which, rows);
            Files.writeString(file.toPath(), csv, StandardCharsets.UTF_8);
            return file;
        }, written -> ui.toasts().success("Exported " + Formats.plural(rows.size(), noun(which, false), noun(which, true))
                + " to " + written.getName() + "."));
    }

    @SuppressWarnings("unchecked")
    static String csv(Kind which, List<?> rows) {
        return switch (which) {
            case SCANS -> Csv.scans((List<ScanRecord>) rows);
            case CAPTURES -> Csv.captures((List<CaptureRecord>) rows);
            case DEVICES -> Csv.devices((List<Device>) rows);
        };
    }

    private static String noun(Kind which, boolean many) {
        return switch (which) {
            case SCANS -> many ? "scans" : "scan";
            case CAPTURES -> many ? "captures" : "capture";
            case DEVICES -> many ? "devices" : "device";
        };
    }

    // Detail ------------------------------------------------------------------------------------

    private void openDetail(Object row) {
        switch (row) {
            case ScanRecord s -> openScan(s.id(), s);
            case CaptureRecord c -> openCapture(c);
            case Device d -> openDevice(d);
            default -> {
            }
        }
    }

    private void showPanel(String title, VBox content, Object row) {
        detailRow = row;
        drawer.setTitle(title);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("ts-history-detail-scroll");
        content.getStyleClass().add("ts-history-detail");
        drawer.setContent(scroll);
        scroll.getStyleClass().remove("ts-drawer-body");
        boolean was = syncing;
        syncing = true;
        try {
            drawer.setOpen(true);
        } finally {
            syncing = was;
        }
    }

    private VBox loadingPanel(String words) {
        VBox box = new VBox(new LoadingIndicator(words));
        box.setAlignment(Pos.TOP_LEFT);
        return box;
    }

    // Scan

    private void openScan(long scanId, ScanRecord record) {
        if (detailWork != null) {
            detailWork.close();
        }
        Object row = record != null ? record : (Object) Long.valueOf(scanId);
        showPanel(record != null ? record.targets() : "Scan", loadingPanel("Loading the scan"), row);
        detailWork = work.run(() -> ui.app().history().scan(scanId), result -> {
            if (detailRow != row) {
                return;
            }
            if (result.isEmpty()) {
                VBox gone = new VBox(Blocks.sentence("This scan is no longer in your history.", true));
                showPanel("Scan", gone, row);
                return;
            }
            showPanel(result.get().request().targets(), scanPanel(scanId, record, result.get()), row);
        });
    }

    private VBox scanPanel(long scanId, ScanRecord record, ScanResult result) {
        VBox content = new VBox(16);
        HBox state = new HBox(8, StateMark.label(HistoryText.scanMark(result.state()), HistoryText.scanWord(result.state())));
        state.setAlignment(Pos.CENTER_LEFT);
        content.getChildren().add(state);
        if (result.error() != null && !result.error().isBlank()) {
            content.getChildren().add(Blocks.sentence(result.error(), false));
        }
        content.getChildren().addAll(
                Blocks.field("Targets", result.request().targets(), true),
                Blocks.pair(Blocks.field("Started", Formats.dateTime(result.startedAt(), ui.clock().getZone()), false),
                        Blocks.field("Took", Formats.duration(result.duration()), false)),
                Blocks.pair(Blocks.field("Profile", record != null ? record.profileName() : result.request().profileId(), false),
                        Blocks.field("Engine", result.engineVersion(), false)),
                Blocks.pair(Blocks.field("Devices up", Formats.ofTotal(result.hostsUp(), result.hostsScanned(), "addresses"), false),
                        Blocks.field("Open ports", Formats.count(result.openPorts()), false)));

        List<Host> up = result.hosts().stream().filter(h -> h.status() == Host.Status.UP).toList();
        VBox hosts = Blocks.section("Devices " + up.size());
        int count = 0;
        for (Host host : up) {
            if (count++ >= 40) {
                hosts.getChildren().add(Blocks.sentence("and " + (up.size() - 40) + " more. Open the scan in the Scanner to see all.", true));
                break;
            }
            Label address = new Label(host.address());
            address.getStyleClass().add("ts-mono");
            address.setMinWidth(Region.USE_PREF_SIZE);
            Label name = new Label(host.hostnames().isEmpty() ? (host.vendor() == null ? "" : host.vendor()) : host.displayName());
            name.getStyleClass().add("ts-secondary");
            name.setMinWidth(0);
            HBox line = Blocks.line(new HBox(8, address, name), Formats.plural(host.openPortCount(), "open", "open"));
            ((HBox) line.getChildren().getFirst()).setMinWidth(0);
            hosts.getChildren().add(line);
        }
        if (up.isEmpty()) {
            hosts.getChildren().add(Blocks.sentence("No device answered.", true));
        }
        content.getChildren().add(hosts);

        VBox findings = Blocks.section("Findings " + result.findings().size());
        if (result.findings().isEmpty()) {
            findings.getChildren().add(Blocks.sentence("Nothing that needs your attention.", true));
        }
        for (Finding finding : result.findings()) {
            Chip chip = Chip.table(HistoryText.severity(finding.severity()), finding.severity().label());
            Label title = new Label(finding.title());
            title.getStyleClass().add("ts-body-strong");
            title.setWrapText(true);
            title.setMinHeight(Region.USE_PREF_SIZE);
            HBox head = new HBox(8, chip, title);
            head.setAlignment(Pos.TOP_LEFT);
            String where = finding.port() == null ? finding.hostAddress() : Formats.endpoint(finding.hostAddress(), finding.port());
            Label place = new Label(where);
            place.getStyleClass().addAll("ts-mono", "ts-secondary");
            VBox one = new VBox(4, head, place);
            if (finding.advice() != null && !finding.advice().isBlank()) {
                one.getChildren().add(Blocks.sentence(finding.advice(), true));
            }
            findings.getChildren().add(one);
        }
        content.getChildren().add(findings);

        VBox changes = new VBox(8);
        Button open = Buttons.withIcon(Buttons.secondary("Open in Scanner"), Icon.CROSSHAIR);
        open.setOnAction(e -> ui.navigator().show(ViewIds.SCANNER, new NavRequest.ShowScan(scanId)));
        Button compare = Buttons.secondary("Compare with previous");
        compare.setOnAction(e -> compare(scanId, changes, compare));
        Button delete = Buttons.danger("Delete…");
        delete.setOnAction(e -> confirmDeleteScan(scanId, result));
        content.getChildren().addAll(changes, Blocks.buttons(open, compare, delete));
        return content;
    }

    private void compare(long scanId, VBox into, Button compare) {
        compare.setDisable(true);
        into.getChildren().setAll(new LoadingIndicator("Comparing with the previous scan"));
        work.run(() -> {
            Optional<ScanRecord> previous = ui.app().history().previousOf(scanId);
            Optional<ScanDiff> diff = previous.flatMap(p -> ui.app().history().diff(p.id(), scanId));
            return new Object[] {previous.orElse(null), diff.orElse(null)};
        }, found -> {
            compare.setDisable(false);
            ScanRecord previous = (ScanRecord) found[0];
            ScanDiff diff = (ScanDiff) found[1];
            into.getChildren().setAll(changesSection(previous, diff));
        }, problem -> {
            compare.setDisable(false);
            into.getChildren().clear();
            UiWork.toast(ui.toasts(), problem);
        });
    }

    private VBox changesSection(ScanRecord previous, ScanDiff diff) {
        if (previous == null || diff == null) {
            return Blocks.section("Changes", Blocks.sentence(
                    "There is no earlier completed scan of the same targets and ports to compare with.", true));
        }
        String since = Formats.dateTime(previous.startedAt(), ui.clock().getZone());
        VBox section = Blocks.section("Changes since " + since);
        if (diff.unchanged()) {
            section.getChildren().add(Blocks.sentence("Nothing changed since the scan of " + since + ".", true));
            return section;
        }
        for (Host host : diff.newHosts()) {
            section.getChildren().add(changeLine(StateMark.Kind.ADDED, host.address(), "New device"));
        }
        for (Host host : diff.goneHosts()) {
            section.getChildren().add(changeLine(StateMark.Kind.REMOVED, host.address(), "No longer answers"));
        }
        for (PortChange change : diff.portChanges()) {
            StateMark.Kind mark = change.opened() ? StateMark.Kind.ADDED
                    : change.closed() ? StateMark.Kind.REMOVED : StateMark.Kind.CHANGED;
            section.getChildren().add(changeLine(mark, change.hostAddress(), HistoryText.portChange(change)));
        }
        return section;
    }

    private static HBox changeLine(StateMark.Kind mark, String address, String what) {
        Label where = new Label(address);
        where.getStyleClass().add("ts-mono");
        where.setMinWidth(Region.USE_PREF_SIZE);
        Label words = new Label(what);
        words.setWrapText(true);
        words.setMinHeight(Region.USE_PREF_SIZE);
        words.setMinWidth(0);
        HBox line = new HBox(8, StateMark.of(mark), where, words);
        line.setAlignment(Pos.CENTER_LEFT);
        return line;
    }

    private void confirmDeleteScan(long scanId, ScanResult result) {
        DialogBox box = new DialogBox("Delete this scan?")
                .text("The scan of " + result.request().targets() + " from "
                        + Formats.dateTime(result.startedAt(), ui.clock().getZone())
                        + " is removed from your history. The devices it found stay. This cannot be undone.");
        box.cancel("Cancel");
        box.confirmDanger("Delete scan", () -> work.run(() -> ui.app().history().deleteScan(scanId), () -> {
            closeDetail();
            ui.toasts().info("Deleted the scan of " + result.request().targets() + ".");
        }));
        box.show(ui.dialogs(), true);
    }

    // Capture

    private void openCaptureById(long captureId) {
        work.run(() -> ui.app().history().capture(captureId), found -> {
            if (found.isPresent()) {
                openCapture(found.get());
            } else {
                ui.toasts().info("That capture is no longer in your history.");
            }
        });
    }

    private void openCapture(CaptureRecord record) {
        if (detailWork != null) {
            detailWork.close();
        }
        showPanel(record.summary().sourceName(), capturePanel(record), record);
    }

    private VBox capturePanel(CaptureRecord record) {
        CaptureSummary s = record.summary();
        VBox content = new VBox(16);
        HBox state = new HBox(8, s.live() ? new Chip(Chip.Variant.NEUTRAL, "Live capture")
                : new Chip(Chip.Variant.INFO, "Opened file"));
        if (s.stopReason() != null) {
            state.getChildren().add(StateMark.label(StateMark.Kind.STOPPED, s.stopReason().label()));
        }
        state.setAlignment(Pos.CENTER_LEFT);
        content.getChildren().addAll(state,
                Blocks.pair(Blocks.field(s.live() ? "Connection" : "File", s.sourceName(), false),
                        Blocks.field("Capture filter", blankToDash(s.captureFilter()), true)),
                Blocks.pair(Blocks.field("Started", Formats.dateTime(s.startedAt(), ui.clock().getZone()), false),
                        Blocks.field("Duration", Formats.duration(s.duration()), false)),
                Blocks.pair(Blocks.field("Packets", Formats.count(s.packets()), true),
                        Blocks.field("Size", Formats.bytes(s.bytes()), true)));
        if (s.dropped() > 0) {
            content.getChildren().add(Blocks.field("Dropped", Formats.plural(s.dropped(), "packet", "packets"), true));
        }

        VBox mix = Blocks.section("Protocol mix");
        List<HistoryText.FamilyShare> shares = HistoryText.mix(s);
        double largest = shares.stream().mapToDouble(HistoryText.FamilyShare::fraction).max().orElse(1);
        for (HistoryText.FamilyShare share : shares) {
            Label name = new Label(share.family().label(), Glyph.family(share.family()));
            name.setGraphicTextGap(8);
            name.setMinWidth(96);
            name.setPrefWidth(96);
            Region bar = new Region();
            bar.getStyleClass().addAll("ts-history-bar", Glyph.familyStyleClass(share.family()));
            bar.setPrefWidth(Math.max(2, 120 * share.fraction() / largest));
            bar.setMaxWidth(Region.USE_PREF_SIZE);
            StackPane track = new StackPane(bar);
            track.setAlignment(Pos.CENTER_LEFT);
            track.setPrefWidth(124);
            track.setMinWidth(0);
            HBox.setHgrow(track, Priority.ALWAYS);
            Label percent = new Label(Formats.percent(share.fraction()));
            percent.getStyleClass().add("ts-mono");
            percent.setMinWidth(Region.USE_PREF_SIZE);
            HBox line = new HBox(8, name, track, percent);
            line.setAlignment(Pos.CENTER_LEFT);
            mix.getChildren().add(line);
        }
        if (shares.isEmpty()) {
            mix.getChildren().add(Blocks.sentence("No packets were captured.", true));
        }
        content.getChildren().add(mix);

        VBox talkers = Blocks.section("Top talkers");
        for (Talker talker : s.topTalkers()) {
            Label address = new Label(talker.address());
            address.getStyleClass().add("ts-mono");
            address.setMinWidth(0);
            talkers.getChildren().add(Blocks.line(address, Formats.bytes(talker.bytes())));
        }
        if (s.topTalkers().isEmpty()) {
            talkers.getChildren().add(Blocks.sentence("No traffic was recorded.", true));
        }
        content.getChildren().add(talkers);

        List<Button> buttons = new ArrayList<>();
        if (s.savedFile() != null) {
            content.getChildren().add(Blocks.field("Saved as", s.savedFile(), true));
            Button open = Buttons.withIcon(Buttons.secondary("Open file"), Icon.FOLDER);
            open.setOnAction(e -> ui.navigator().show(ViewIds.CAPTURE, new NavRequest.OpenCaptureFile(Path.of(s.savedFile()))));
            buttons.add(open);
        } else {
            content.getChildren().add(Blocks.sentence(
                    "Only this summary was kept. Packets are kept only when you save a capture as a file.", true));
        }
        Button delete = Buttons.danger("Delete…");
        delete.setOnAction(e -> confirmDeleteCapture(record));
        buttons.add(delete);
        content.getChildren().add(Blocks.buttons(buttons.toArray(Button[]::new)));
        return content;
    }

    private void confirmDeleteCapture(CaptureRecord record) {
        CaptureSummary s = record.summary();
        DialogBox box = new DialogBox("Delete this capture record?")
                .text("The summary of the capture on " + s.sourceName() + " from "
                        + Formats.dateTime(s.startedAt(), ui.clock().getZone()) + " is removed from your history."
                        + (s.savedFile() != null ? " The file you saved stays where it is." : "")
                        + " This cannot be undone.");
        box.cancel("Cancel");
        box.confirmDanger("Delete record", () -> work.run(() -> ui.app().history().deleteCapture(record.id()), () -> {
            closeDetail();
            ui.toasts().info("Deleted the capture record of " + s.sourceName() + ".");
        }));
        box.show(ui.dialogs(), true);
    }

    // Device

    private void openDevice(Device device) {
        if (detailWork != null) {
            detailWork.close();
        }
        VBox timeline = Blocks.section("Timeline", new LoadingIndicator("Loading when it was seen"));
        showPanel(device.displayName(), devicePanel(device, timeline), device);
        detailWork = work.run(() -> ui.app().inventory().sightings(device.id(), TIMELINE_LIMIT),
                sightings -> fillTimeline(timeline, sightings));
    }

    private VBox devicePanel(Device device, VBox timeline) {
        VBox content = new VBox(16);
        HBox state = new HBox(8, StateMark.label(DeviceStatus.mark(device), DeviceStatus.word(device)));
        state.setAlignment(Pos.CENTER_LEFT);
        if (device.gateway()) {
            state.getChildren().add(new Chip(Chip.Variant.NEUTRAL, "Gateway"));
        }
        Label address = new Label(device.address());
        address.getStyleClass().add("ts-mono-lg");
        content.getChildren().addAll(state, address,
                Blocks.pair(Blocks.field("MAC", device.mac() == null ? null : Formats.mac(device.mac()), true),
                        Blocks.field("Vendor", device.vendor(), false)),
                Blocks.pair(Blocks.field("Hostname", device.hostname(), false),
                        Blocks.field("System", device.osFamily(), false)),
                Blocks.pair(Blocks.field("First seen", Formats.dateTime(device.firstSeen(), ui.clock().getZone()), false),
                        Blocks.field("Last seen", Formats.dateTime(device.lastSeen(), ui.clock().getZone()), false)),
                Blocks.field("Open ports", device.openPorts().isEmpty() ? "None found in the latest scan"
                        : String.join(", ", device.openPorts().stream().map(String::valueOf).toList()), !device.openPorts().isEmpty()));

        TextField label = new TextField(device.label() == null ? "" : device.label());
        label.setPromptText(device.hostname() != null ? device.hostname() : device.address());
        FormField name = new FormField("Name", label);
        TextArea notes = new TextArea(device.notes());
        notes.setWrapText(true);
        notes.setPrefRowCount(3);
        FormField notesField = new FormField("Notes", notes);
        Label saved = new Label("Saved", Icons.of(Icon.CHECK));
        saved.getStyleClass().add("ts-history-saved");
        saved.setVisible(savedDeviceId == device.id());
        Button save = Buttons.secondary("Save");
        save.setOnAction(e -> {
            String newLabel = label.getText() == null ? "" : label.getText().strip();
            String newNotes = notes.getText() == null ? "" : notes.getText();
            work.run(() -> ui.app().inventory().describe(device.id(), newLabel.isEmpty() ? null : newLabel, newNotes),
                    done -> {
                        savedDeviceId = device.id();
                        saved.setVisible(true);
                        PauseTransition hide = new PauseTransition(Duration.seconds(2));
                        hide.setOnFinished(f -> {
                            savedDeviceId = -1;
                            saved.setVisible(false);
                        });
                        hide.play();
                    });
        });
        HBox saveRow = new HBox(12, save, saved);
        saveRow.setAlignment(Pos.CENTER_LEFT);
        content.getChildren().add(new VBox(12, Blocks.heading("Your name and notes"), name, notesField, saveRow));

        content.getChildren().add(timeline);

        Button map = Buttons.withIcon(Buttons.secondary("Show on map"), Icon.MAP_PIN);
        map.setOnAction(e -> ui.navigator().show(ViewIds.TOPOLOGY, new NavRequest.ShowDevice(device.address())));
        List<Button> buttons = new ArrayList<>(List.of(map));
        if (device.recent()) {
            Button known = Buttons.withIcon(Buttons.secondary("Mark as known"), Icon.CHECK);
            known.setOnAction(e -> DeviceActions.markKnown(ui, work, device, null));
            buttons.add(known);
        }
        Button forget = Buttons.danger("Forget…");
        forget.setOnAction(e -> DeviceActions.forget(ui, work, device, this::closeDetail));
        buttons.add(forget);
        content.getChildren().add(Blocks.buttons(buttons.toArray(Button[]::new)));
        return content;
    }

    private void fillTimeline(VBox timeline, List<DeviceSighting> sightings) {
        timeline.getChildren().setAll(Blocks.heading("Timeline"));
        if (sightings.isEmpty()) {
            timeline.getChildren().add(Blocks.sentence("No scan recorded this device yet.", true));
            return;
        }
        Instant now = ui.clock().instant();
        for (DeviceSighting sighting : sightings) {
            Label when = new Label(Formats.seen(sighting.at(), now, ui.clock().getZone()).equals("now") ? "now"
                    : Formats.dateTime(sighting.at(), ui.clock().getZone()));
            when.setMinWidth(0);
            Label ports = new Label(Formats.plural(sighting.openPorts().size(), "open port", "open ports"));
            ports.getStyleClass().add("ts-secondary");
            ports.setMinWidth(Region.USE_PREF_SIZE);
            HBox line = new HBox(8, StateMark.of(StateMark.Kind.ON), when, Toolbars.spacer(), ports);
            line.setAlignment(Pos.CENTER_LEFT);
            if (sighting.scanId() > 0) {
                Hyperlink scan = new Hyperlink("Scan");
                long id = sighting.scanId();
                scan.setAccessibleText("Open the scan of " + Formats.dateTime(sighting.at(), ui.clock().getZone()));
                scan.setOnAction(e -> accept(new NavRequest.ShowScan(id)));
                scan.setMinWidth(Region.USE_PREF_SIZE);
                line.getChildren().add(scan);
            }
            timeline.getChildren().add(line);
        }
    }

    private static String blankToDash(String text) {
        return text == null || text.isBlank() ? "—" : text;
    }

    // For shots and tests -----------------------------------------------------------------------

    boolean loaded() {
        return loaded.contains(kind) && (loading == null || loading.done());
    }

    boolean detailOpen() {
        return drawer.isOpen();
    }

    Kind kind() {
        return kind;
    }

    String summaryText() {
        return summary.getText();
    }

    void search(String text) {
        search.setText(text);
        debounce.stop();
        query = text.strip();
        reload();
    }

    void showKind(Kind which) {
        segments.setValue(which);
    }

    int rows() {
        return currentTable().getItems().size();
    }

    /** Selects the first row as a click would. */
    void selectFirst() {
        if (!currentTable().getItems().isEmpty()) {
            currentTable().getSelectionModel().select(0);
        }
    }

    /** Runs Compare with previous of the open scan, as a click would. */
    boolean compareOpenScan() {
        Node content = drawerContent();
        if (content == null) {
            return false;
        }
        return content.lookupAll(".button").stream()
                .filter(n -> n instanceof Button b && "Compare with previous".equals(b.getText()))
                .findFirst().map(n -> {
                    ((Button) n).fire();
                    return true;
                }).orElse(false);
    }

    private Node drawerContent() {
        return drawer.lookup(".ts-history-detail");
    }
}
