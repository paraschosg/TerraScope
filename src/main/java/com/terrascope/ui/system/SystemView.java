package com.terrascope.ui.system;

import com.terrascope.model.system.DiskUsage;
import com.terrascope.model.system.SystemField;
import com.terrascope.model.system.SystemGroup;
import com.terrascope.model.system.SystemLoad;
import com.terrascope.model.system.SystemReport;
import com.terrascope.model.system.SystemSection;
import com.terrascope.model.system.SystemSummary;
import com.terrascope.model.system.SystemUnits;
import com.terrascope.service.SystemInfoService;
import com.terrascope.ui.kit.Banner;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.Card;
import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.StatStrip;
import com.terrascope.ui.kit.StatTile;
import com.terrascope.ui.kit.StatePane;
import com.terrascope.ui.kit.Switch;
import com.terrascope.ui.kit.Tips;
import com.terrascope.ui.kit.Tone;
import com.terrascope.ui.kit.Toolbars;
import com.terrascope.ui.kit.UiWork;
import com.terrascope.ui.shell.Command;
import com.terrascope.ui.shell.CommandTarget;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.css.PseudoClass;
import javafx.geometry.HPos;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import javafx.util.Duration;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * System: everything TerraScope can read about this computer. A toolbar with Refresh, Copy, Export
 * and the switch that shows serial numbers and other identifiers (hidden by default); headline
 * tiles; live processor, memory and storage use; and the full report by section, with a search
 * across every fact. Read-only: nothing is sent and nothing is stored.
 */
public final class SystemView implements View, CommandTarget {

    static final Duration LOAD_INTERVAL = Duration.seconds(2);
    static final double SECTIONS_WIDTH = 220;
    static final double LABEL_WIDTH = 200;
    /** Below this height the live cards step aside so the details keep room; the tiles still show memory. */
    static final double SHORT_HEIGHT = 820;
    private static final PseudoClass HIGH = PseudoClass.getPseudoClass("high");
    private static final String MASK = "••••••••";

    private final UiContext ui;
    private final SystemInfoService service;
    private final ZoneId zone;
    private final UiWork.Scope work;
    private final BorderPane root = new BorderPane();
    private final StatePane body = new StatePane();
    private final Button refresh = Buttons.withIcon(Buttons.secondary("Refresh"), Icon.REFRESH_CW);
    private final Button copy = Buttons.withIcon(Buttons.ghost("Copy report"), Icon.COPY);
    private final Button export = Buttons.withIcon(Buttons.ghost("Export…"), Icon.DOWNLOAD);
    private final Switch identifiers = new Switch(false);
    private final Label readAt = new Label();
    private final Banner note = new Banner(Tone.INFO, SystemWords.READ_ONLY);
    private final StatTile computerTile = new StatTile("Computer", "", "");
    private final StatTile windowsTile = new StatTile("Windows", "", "");
    private final StatTile processorTile = new StatTile("Processor", "", "");
    private final StatTile memoryTile = new StatTile("Memory", "", "");
    private final StatTile uptimeTile = new StatTile("Up for", "", "");
    private final Label cpuValue = new Label("—");
    private final Meter cpuMeter = new Meter("Processor load");
    private final Label cpuCaption = new Label("Updated every 2 seconds");
    private final Label memoryValue = new Label("—");
    private final Meter memoryMeter = new Meter("Memory in use");
    private final Label memoryCaption = new Label();
    private final VBox diskRows = new VBox(10);
    private final ListView<SystemSection> sections = new ListView<>();
    private final TextField search = new TextField();
    private final Label detailTitle = new Label();
    private final VBox detail = new VBox(12);
    private final ScrollPane detailScroll = new ScrollPane(detail);
    private final Timeline loadTimer;

    private SystemReport report;
    private SystemLoad lastLoad;
    private UiWork.Handle loading;
    private UiWork.Handle refreshing;
    private boolean shown;
    private boolean disposed;

    public SystemView(UiContext ui) {
        this.ui = Objects.requireNonNull(ui);
        this.service = ui.app().systemInfo();
        this.zone = ui.clock().getZone();
        this.work = new UiWork.Scope(ui.toasts());

        refresh.setOnAction(e -> refresh());
        Tips.install(refresh, "Read this computer's details again");
        copy.setOnAction(e -> copyReport());
        Tips.install(copy, "Copy the whole report as text");
        export.setOnAction(e -> exportReport());
        Tips.install(export, "Save the report as a text or JSON file");
        Label identifiersLabel = new Label("Show serial numbers and IDs");
        identifiersLabel.setMinWidth(Region.USE_PREF_SIZE);
        identifiersLabel.setLabelFor(identifiers);
        identifiers.setAccessibleText("Show serial numbers and IDs");
        identifiers.setMinWidth(Region.USE_PREF_SIZE);
        Tips.install(identifiers, SystemWords.IDENTIFIERS_TIP);
        identifiers.selectedProperty().addListener((o, was, on) -> showDetail());
        readAt.getStyleClass().add("ts-caption");
        readAt.setMinWidth(0);
        HBox toolbar = Toolbars.ruledBar(refresh, Toolbars.separator(), copy, export, Toolbars.separator(),
                identifiersLabel, identifiers, Toolbars.spacer(), readAt);
        copy.setDisable(true);
        export.setDisable(true);

        note.getStyleClass().add("ts-system-note");

        StatStrip tiles = new StatStrip(computerTile, windowsTile, processorTile, memoryTile, uptimeTile);
        tiles.getStyleClass().add("ts-system-tiles");

        HBox live = new HBox(16, cpuCard(), memoryCard(), storageCard());
        live.getStyleClass().add("ts-system-live");

        VBox top = new VBox(note, tiles, live);
        top.setMinWidth(0);
        root.heightProperty().addListener((o, was, now) -> {
            boolean room = now.doubleValue() >= SHORT_HEIGHT;
            live.setVisible(room);
            live.setManaged(room);
        });

        sections.getStyleClass().add("ts-system-sections");
        sections.setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(SystemSection item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.title());
            }
        });
        sections.setMinWidth(SECTIONS_WIDTH);
        sections.setPrefWidth(SECTIONS_WIDTH);
        sections.setMaxWidth(SECTIONS_WIDTH);
        sections.setAccessibleText("Sections");
        sections.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> {
            if (now != null && !search.getText().isBlank()) {
                search.clear();
            }
            showDetail();
        });

        search.setPromptText("Search every fact, e.g. serial, MAC, driver");
        search.setAccessibleText("Search system information");
        search.setPrefWidth(360);
        search.setMaxWidth(420);
        search.setMinWidth(160);
        search.textProperty().addListener((o, was, now) -> showDetail());
        search.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ESCAPE && !search.getText().isEmpty()) {
                search.clear();
                e.consume();
            }
        });
        detailTitle.getStyleClass().add("ts-title");
        detailTitle.setMinWidth(0);
        HBox detailHeader = new HBox(16, detailTitle, Toolbars.spacer(), search);
        detailHeader.setAlignment(Pos.CENTER_LEFT);
        detailHeader.getStyleClass().add("ts-system-detail-header");
        detail.getStyleClass().add("ts-system-detail");
        detail.setFillWidth(true);
        detailScroll.setFitToWidth(true);
        detailScroll.getStyleClass().add("ts-system-detail-scroll");
        VBox.setVgrow(detailScroll, Priority.ALWAYS);
        VBox right = new VBox(detailHeader, detailScroll);
        right.setMinSize(0, 0);
        HBox.setHgrow(right, Priority.ALWAYS);
        HBox bottom = new HBox(sections, right);
        bottom.setMinHeight(0);
        VBox.setVgrow(bottom, Priority.ALWAYS);

        VBox content = new VBox(top, bottom);
        content.setMinSize(0, 0);
        body.setContent(content);

        root.setTop(toolbar);
        root.setCenter(body);
        root.getStyleClass().add("ts-system");
        root.getStylesheets().add(Objects.requireNonNull(SystemView.class.getResource("system.css")).toExternalForm());
        root.setMinSize(0, 0);

        loadTimer = new Timeline(new KeyFrame(LOAD_INTERVAL, e -> pollLoad()));
        loadTimer.setCycleCount(Animation.INDEFINITE);
        body.showLoading(SystemWords.READING);
    }

    @Override
    public String id() {
        return ViewIds.SYSTEM;
    }

    @Override
    public String title() {
        return "System";
    }

    @Override
    public Node node() {
        return root;
    }

    @Override
    public void onShown() {
        shown = true;
        if (report == null && loading == null) {
            loading = body.load(service::report, this::render, SystemWords.READING);
        }
        pollLoad();
        loadTimer.play();
    }

    @Override
    public void onHidden() {
        shown = false;
        loadTimer.stop();
    }

    @Override
    public boolean handle(Command command) {
        if (command == Command.CLOSE && !search.getText().isEmpty()) {
            search.clear();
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
        loadTimer.stop();
        body.dispose();
        work.close();
    }

    // Loading -------------------------------------------------------------------------------------

    private void refresh() {
        if (refreshing != null && !refreshing.done()) {
            return;
        }
        if (report == null) {
            loading = body.load(service::report, this::render, SystemWords.READING);
            return;
        }
        refresh.setDisable(true);
        refresh.setText("Reading…");
        refreshing = work.run(service::report, fresh -> {
            restoreRefresh();
            render(fresh);
            ui.toasts().success("System information read again");
        }, problem -> {
            restoreRefresh();
            UiWork.toast(ui.toasts(), problem);
        });
    }

    private void restoreRefresh() {
        refresh.setDisable(false);
        refresh.setText("Refresh");
    }

    private void pollLoad() {
        if (!shown || disposed) {
            return;
        }
        work.run(service::load, this::showLoad);
    }

    // Rendering -----------------------------------------------------------------------------------

    void render(SystemReport fresh) {
        if (disposed) {
            return;
        }
        loading = null;
        SystemSection.Kind selected = sections.getSelectionModel().getSelectedItem() == null ? null
                : sections.getSelectionModel().getSelectedItem().kind();
        report = fresh;
        SystemSummary s = fresh.summary();
        readAt.setText("Read at " + Formats.time(fresh.takenAt(), zone) + " · "
                + Formats.plural(fresh.fieldCount(), "fact", "facts"));
        copy.setDisable(false);
        export.setDisable(false);
        if (fresh.complete()) {
            note.setTone(Tone.INFO);
            note.setText(SystemWords.READ_ONLY);
        } else {
            note.setTone(Tone.WARNING);
            note.setText(fresh.limitation());
        }

        computerTile.setValue(orDash(s.computerName()));
        computerTile.setDelta(s.model());
        windowsTile.setValue(orDash(s.operatingSystem()));
        windowsTile.setDelta(s.osVersion());
        processorTile.setValue(orDash(SystemWords.processorModel(s.processor())));
        processorTile.setDelta(SystemWords.processorLine(s.processor(), s.cores(), s.logicalProcessors()));
        memoryTile.setValue(s.memoryTotalBytes() > 0 ? SystemUnits.bytes(s.memoryTotalBytes()) : "—");
        memoryTile.setDelta("installed");
        showUptime();

        diskRows.getChildren().clear();
        for (DiskUsage disk : s.disks()) {
            diskRows.getChildren().add(diskRow(disk));
        }
        if (s.disks().isEmpty()) {
            Label none = new Label("No local drives found");
            none.getStyleClass().add("ts-caption");
            diskRows.getChildren().add(none);
        }

        sections.getItems().setAll(fresh.sections());
        SystemSection again = selected == null ? null
                : fresh.section(selected).orElse(null);
        sections.getSelectionModel().select(again != null ? again
                : fresh.sections().isEmpty() ? null : fresh.sections().getFirst());
        showDetail();
        if (lastLoad != null) {
            showLoad(lastLoad);
        }
    }

    private void showLoad(SystemLoad load) {
        if (disposed) {
            return;
        }
        lastLoad = load;
        if (load.cpuKnown()) {
            cpuValue.setText(Formats.percent(load.cpu()));
            cpuMeter.setFraction(load.cpu());
        }
        if (load.memoryTotalBytes() > 0) {
            memoryValue.setText(Formats.percent(load.memoryFraction()));
            memoryMeter.setFraction(load.memoryFraction());
            String used = SystemUnits.bytes(load.memoryUsedBytes()) + " of " + SystemUnits.bytes(load.memoryTotalBytes());
            memoryCaption.setText(used + " in use");
            if (report != null) {
                memoryTile.setDelta(SystemUnits.bytes(load.memoryUsedBytes()) + " in use");
            }
        }
        showUptime();
    }

    private void showUptime() {
        if (report == null) {
            return;
        }
        java.time.Duration uptime = report.summary().uptime();
        if (uptime.isZero()) {
            uptimeTile.setValue("—");
            uptimeTile.setDelta("");
            return;
        }
        if (lastLoad != null && lastLoad.at().isAfter(report.takenAt())) {
            uptime = uptime.plus(java.time.Duration.between(report.takenAt(), lastLoad.at()));
        }
        uptimeTile.setValue(Formats.duration(uptime.truncatedTo(java.time.temporal.ChronoUnit.MINUTES)));
        uptimeTile.setDelta("since " + Formats.dateTime(report.takenAt().minus(report.summary().uptime()), zone));
    }

    private void showDetail() {
        detail.getChildren().clear();
        if (report == null) {
            return;
        }
        String query = search.getText() == null ? "" : search.getText().strip().toLowerCase(Locale.ROOT);
        if (!query.isEmpty()) {
            showMatches(query);
            return;
        }
        SystemSection section = sections.getSelectionModel().getSelectedItem();
        if (section == null) {
            detailTitle.setText("");
            return;
        }
        detailTitle.setText(section.title());
        for (SystemGroup group : section.groups()) {
            detail.getChildren().add(groupCard(group.heading(), group.fields()));
        }
        detailScroll.setVvalue(0);
    }

    private void showMatches(String query) {
        int count = 0;
        for (SystemSection section : report.sections()) {
            for (SystemGroup group : section.groups()) {
                List<SystemField> matching = new ArrayList<>();
                for (SystemField field : group.fields()) {
                    if (matches(field, query)) {
                        matching.add(field);
                    }
                }
                if (!matching.isEmpty()) {
                    count += matching.size();
                    String heading = group.heading().isEmpty() ? section.title() : section.title() + " · " + group.heading();
                    detail.getChildren().add(groupCard(heading, matching));
                }
            }
        }
        detailTitle.setText(count == 0 ? "No matches" : Formats.plural(count, "match", "matches"));
        if (count == 0) {
            EmptyState empty = new EmptyState(Icon.SEARCH, "Nothing matches “" + search.getText().strip() + "”",
                    "Try another word, such as the name of a device, a model number or an address."
                            + (identifiers.isSelected() ? "" : " Hidden serial numbers and IDs are not searched."));
            detail.getChildren().add(empty);
        }
        detailScroll.setVvalue(0);
    }

    private boolean matches(SystemField field, String query) {
        String value = SystemReportText.value(field, identifiers.isSelected());
        return field.label().toLowerCase(Locale.ROOT).contains(query)
                || (!value.equals(SystemReportText.HIDDEN) && value.toLowerCase(Locale.ROOT).contains(query));
    }

    private Card groupCard(String heading, List<SystemField> fields) {
        Card card = new Card(heading.isEmpty() ? null : heading);
        card.getStyleClass().add("ts-system-group");
        GridPane grid = new GridPane();
        grid.getStyleClass().add("ts-system-fields");
        grid.setHgap(16);
        grid.setVgap(6);
        ColumnConstraints labels = new ColumnConstraints(LABEL_WIDTH * 0.6, LABEL_WIDTH, LABEL_WIDTH);
        labels.setHalignment(HPos.LEFT);
        ColumnConstraints values = new ColumnConstraints();
        values.setHgrow(Priority.ALWAYS);
        values.setFillWidth(true);
        grid.getColumnConstraints().setAll(labels, values);
        int row = 0;
        boolean show = identifiers.isSelected();
        for (SystemField field : fields) {
            Label label = new Label(field.label());
            label.getStyleClass().add("ts-secondary");
            label.setMinWidth(0);
            label.setWrapText(true);
            boolean hidden = field.sensitive() && !show;
            Label value = new Label(hidden ? MASK : field.value());
            value.getStyleClass().add(hidden ? "ts-system-hidden" : "ts-body");
            value.setWrapText(true);
            value.setMinWidth(0);
            value.setMaxWidth(Double.MAX_VALUE);
            if (hidden) {
                Tips.install(value, SystemWords.HIDDEN_TIP);
                value.setAccessibleText(field.label() + ": hidden");
            } else {
                value.setAccessibleText(field.label() + ": " + field.value());
                MenuItem copyValue = new MenuItem("Copy “" + field.label() + "”");
                copyValue.setOnAction(e -> {
                    put(field.value());
                    ui.toasts().info("Copied " + field.label().toLowerCase(Locale.ROOT));
                });
                value.setContextMenu(new ContextMenu(copyValue));
            }
            grid.add(label, 0, row);
            grid.add(value, 1, row);
            row++;
        }
        card.setContent(grid);
        card.setMaxWidth(Double.MAX_VALUE);
        return card;
    }

    // Live cards ----------------------------------------------------------------------------------

    private Card cpuCard() {
        Card card = new Card("Processor load");
        cpuValue.getStyleClass().add("ts-stat");
        cpuCaption.getStyleClass().add("ts-caption");
        cpuCaption.setWrapText(true);
        card.setContent(new VBox(8, cpuValue, cpuMeter, cpuCaption));
        card.setPrefWidth(240);
        card.setMinWidth(180);
        card.getStyleClass().add("ts-system-live-card");
        return card;
    }

    private Card memoryCard() {
        Card card = new Card("Memory in use");
        memoryValue.getStyleClass().add("ts-stat");
        memoryCaption.getStyleClass().add("ts-caption");
        memoryCaption.setWrapText(true);
        card.setContent(new VBox(8, memoryValue, memoryMeter, memoryCaption));
        card.setPrefWidth(240);
        card.setMinWidth(180);
        card.getStyleClass().add("ts-system-live-card");
        return card;
    }

    private Card storageCard() {
        Card card = new Card("Storage");
        ScrollPane scroll = new ScrollPane(diskRows);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("ts-system-disks-scroll");
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        card.setContent(scroll);
        card.setMinWidth(260);
        HBox.setHgrow(card, Priority.ALWAYS);
        card.getStyleClass().add("ts-system-live-card");
        return card;
    }

    private Node diskRow(DiskUsage disk) {
        Label name = new Label(disk.displayName() + (disk.fileSystem().isEmpty() ? "" : "  ·  " + disk.fileSystem()));
        name.getStyleClass().add("ts-body-strong");
        name.setMinWidth(0);
        Label free = new Label(SystemUnits.bytes(disk.freeBytes()) + " free of " + SystemUnits.bytes(disk.totalBytes()));
        free.getStyleClass().add("ts-caption");
        free.setMinWidth(Region.USE_PREF_SIZE);
        HBox head = new HBox(8, name, Toolbars.spacer(), free);
        head.setAlignment(Pos.BASELINE_LEFT);
        Meter meter = new Meter(disk.displayName() + " used");
        meter.setFraction(disk.usedFraction());
        VBox row = new VBox(4, head, meter);
        row.setAccessibleText(disk.displayName() + ": " + SystemUnits.percent(disk.usedFraction()) + " used, "
                + free.getText());
        return row;
    }

    // Copy and export -----------------------------------------------------------------------------

    private void copyReport() {
        if (report == null) {
            return;
        }
        put(SystemReportText.text(report, identifiers.isSelected(), zone));
        ui.toasts().success(identifiers.isSelected() ? "Copied the system report"
                : "Copied the system report (serial numbers and IDs hidden)");
    }

    private void exportReport() {
        if (report == null) {
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Export system report");
        FileChooser.ExtensionFilter text = new FileChooser.ExtensionFilter("Text file (*.txt)", "*.txt");
        FileChooser.ExtensionFilter json = new FileChooser.ExtensionFilter("JSON file (*.json)", "*.json");
        chooser.getExtensionFilters().addAll(text, json);
        chooser.setInitialFileName(SystemReportText.fileName(report, zone) + ".txt");
        Window window = root.getScene() == null ? null : root.getScene().getWindow();
        File file = chooser.showSaveDialog(window);
        if (file == null) {
            return;
        }
        boolean asJson = file.getName().toLowerCase(Locale.ROOT).endsWith(".json")
                || (chooser.getSelectedExtensionFilter() == json && !file.getName().toLowerCase(Locale.ROOT).endsWith(".txt"));
        SystemReport current = report;
        boolean show = identifiers.isSelected();
        String contents = asJson ? SystemReportText.json(current, show) : SystemReportText.text(current, show, zone);
        work.run(() -> Files.writeString(file.toPath(), contents, StandardCharsets.UTF_8),
                () -> ui.toasts().success("Saved " + file.getName()));
    }

    private static void put(String text) {
        ClipboardContent content = new ClipboardContent();
        content.putString(text);
        Clipboard.getSystemClipboard().setContent(content);
    }

    private static String orDash(String value) {
        return value == null || value.isBlank() ? "—" : value;
    }

    // For tests -----------------------------------------------------------------------------------

    boolean loaded() {
        return report != null;
    }

    SystemReport report() {
        return report;
    }

    StatePane body() {
        return body;
    }

    ListView<SystemSection> sectionList() {
        return sections;
    }

    void select(SystemSection.Kind kind) {
        report.section(kind).ifPresent(s -> sections.getSelectionModel().select(s));
    }

    void search(String text) {
        search.setText(text);
    }

    void showIdentifiers(boolean on) {
        identifiers.setSelected(on);
    }

    String detailTitle() {
        return detailTitle.getText();
    }

    /** "label: value" for every field the detail pane shows, as shown. */
    List<String> shownFields() {
        List<String> lines = new ArrayList<>();
        for (Node node : detail.getChildren()) {
            if (node instanceof Card card && card.body().getContent() instanceof GridPane grid) {
                List<Node> cells = grid.getChildren();
                for (int i = 0; i + 1 < cells.size(); i += 2) {
                    lines.add(((Label) cells.get(i)).getText() + ": " + ((Label) cells.get(i + 1)).getText());
                }
            }
        }
        return lines;
    }

    String cpuText() {
        return cpuValue.getText();
    }

    String memoryText() {
        return memoryValue.getText();
    }

    int diskRowCount() {
        return diskRows.getChildren().size();
    }

    /** What the note above the tiles says. */
    String noteText() {
        return report == null || report.complete() ? SystemWords.READ_ONLY : report.limitation();
    }

    String tileValue(String label) {
        return switch (label) {
            case "computer" -> computerTile.value();
            case "windows" -> windowsTile.value();
            case "processor" -> processorTile.value();
            case "memory" -> memoryTile.value();
            case "uptime" -> uptimeTile.value();
            default -> "";
        };
    }

    /** A thin bar for a fraction 0..1; warns from 90 %. */
    static final class Meter extends Region {
        private final Region fill = new Region();
        private final String what;
        private double fraction;

        Meter(String what) {
            this.what = what;
            getStyleClass().add("ts-system-meter");
            fill.getStyleClass().add("ts-system-meter-fill");
            fill.setManaged(false);
            getChildren().add(fill);
            setMinHeight(8);
            setPrefHeight(8);
            setMaxHeight(8);
            setMinWidth(40);
            setPadding(Insets.EMPTY);
            setAccessibleRole(AccessibleRole.TEXT);
            setAccessibleText(what);
        }

        void setFraction(double value) {
            fraction = Math.clamp(Double.isNaN(value) ? 0 : value, 0, 1);
            pseudoClassStateChanged(HIGH, fraction >= 0.9);
            setAccessibleText(what + ": " + Formats.percent(fraction));
            requestLayout();
        }

        double fraction() {
            return fraction;
        }

        @Override
        protected double computePrefWidth(double height) {
            return 160;
        }

        @Override
        protected void layoutChildren() {
            fill.resizeRelocate(0, 0, snapSizeX(getWidth() * fraction), getHeight());
        }
    }
}
