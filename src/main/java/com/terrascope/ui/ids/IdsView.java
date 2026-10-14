package com.terrascope.ui.ids;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.terrascope.core.Fx;
import com.terrascope.model.capture.CaptureInterface;
import com.terrascope.model.ids.Detector;
import com.terrascope.model.ids.IdsAlert;
import com.terrascope.model.ids.IdsStats;
import com.terrascope.model.ids.RuleSet;
import com.terrascope.service.IdsException;
import com.terrascope.service.IdsService;
import com.terrascope.ui.kit.Banner;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.Card;
import com.terrascope.ui.kit.Chip;
import com.terrascope.ui.kit.Choices;
import com.terrascope.ui.kit.Drawer;
import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Problem;
import com.terrascope.ui.kit.SegmentedControl;
import com.terrascope.ui.kit.StatStrip;
import com.terrascope.ui.kit.StatTile;
import com.terrascope.ui.kit.StateMark;
import com.terrascope.ui.kit.Switch;
import com.terrascope.ui.kit.Tables;
import com.terrascope.ui.kit.Tips;
import com.terrascope.ui.kit.Tone;
import com.terrascope.ui.kit.Toolbars;
import com.terrascope.ui.kit.UiWork;
import com.terrascope.ui.shell.Command;
import com.terrascope.ui.shell.CommandTarget;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Intrusion detection: watch an adapter (or analyse a capture file) with Suricata-compatible rules
 * and behavioural detectors. The Alerts page shows what was found, filterable by severity and text,
 * with a drawer for the evidence (passwords masked), how it was found and what to do; the Rules page
 * manages rule sets (TerraScope's own and imported Suricata files) and detectors. A running session
 * keeps going when the screen is left and stops when the user signs out.
 */
public final class IdsView implements View, CommandTarget {

    enum Page {
        ALERTS("Alerts"), RULES("Rules");

        final String label;

        Page(String label) {
            this.label = label;
        }
    }

    /** The severity filter: everything, or one severity. */
    enum Filter {
        ALL("All"), HIGH("High"), MEDIUM("Medium"), LOW("Low"), INFO("Information");

        final String label;

        Filter(String label) {
            this.label = label;
        }

        boolean accepts(IdsAlert a) {
            return this == ALL || a.severity().name().equals(name());
        }
    }

    static final double DRAWER_WIDTH = 380;

    private final UiContext ui;
    private final IdsService service;
    private final ZoneId zone;
    private final UiWork.Scope work;
    private final BorderPane root = new BorderPane();
    private final SegmentedControl<Page> pages = new SegmentedControl<>(List.of(Page.values()), p -> p.label, Page.ALERTS);
    private final ComboBox<CaptureInterface> adapter = Choices.combo(List.of(), CaptureInterface::name, null);
    private final Button startStop = Buttons.withIcon(Buttons.primary("Start watching"), Icon.PLAY);
    private final Button analyse = Buttons.withIcon(Buttons.ghost("Analyse file…"), Icon.FOLDER);
    private final Button export = Buttons.withIcon(Buttons.ghost("Export…"), Icon.DOWNLOAD);
    private final Label status = StateMark.label(StateMark.Kind.IDLE, "Not watching");
    private final StatTile packetsTile = new StatTile("Packets inspected", "0", "");
    private final StatTile rateTile = new StatTile("Packets per second", "0", "");
    private final StatTile alertsTile = new StatTile("Alerts", "0", "");
    private final StatTile highTile = new StatTile("High", "0", "");
    private final StatTile rulesTile = new StatTile("Rules in use", "0", "");
    private final SegmentedControl<Filter> filter = new SegmentedControl<>(List.of(Filter.values()), f -> f.label, Filter.ALL);
    private final TextField search = new TextField();
    private final ObservableList<IdsAlert> alerts = FXCollections.observableArrayList();
    private final FilteredList<IdsAlert> filtered = new FilteredList<>(alerts, a -> true);
    private final TableView<IdsAlert> table = Tables.dense(new TableView<>());
    private final Drawer drawer = new Drawer(Side.RIGHT, DRAWER_WIDTH, "", null);
    private final VBox detail = new VBox(14);
    private final VBox rulesBox = new VBox(16);
    private final StackPane pageHost = new StackPane();
    private final VBox alertsPage;
    private final ScrollPane rulesPage;

    private IdsService.Session session;
    private IdsStats stats;
    private String selectedKey;
    private boolean syncing;
    private boolean disposed;

    public IdsView(UiContext ui) {
        this.ui = Objects.requireNonNull(ui);
        this.service = ui.app().ids();
        this.zone = ui.clock().getZone();
        this.work = new UiWork.Scope(ui.toasts());

        pages.setAccessibleText("Alerts or rules");
        pages.valueProperty().addListener((o, was, now) -> showPage(now));
        adapter.setAccessibleText("Network adapter to watch");
        adapter.setPrefWidth(220);
        startStop.setOnAction(e -> startOrStop());
        Tips.install(startStop, "Inspect the traffic on this adapter as it passes");
        analyse.setOnAction(e -> chooseFile());
        Tips.install(analyse, "Inspect a saved .pcap or .pcapng file");
        export.setOnAction(e -> exportAlerts());
        export.setDisable(true);
        status.setMinWidth(0);
        HBox toolbar = Toolbars.ruledBar(pages, Toolbars.separator(), adapter, startStop, analyse, Toolbars.spacer(),
                status, Toolbars.separator(), export);

        Banner note = new Banner(Tone.INFO, IdsWords.ONLY_LISTENS);
        note.getStyleClass().add("ts-ids-note");
        StatStrip tiles = new StatStrip(packetsTile, rateTile, alertsTile, highTile, rulesTile);
        tiles.getStyleClass().add("ts-ids-tiles");

        filter.setAccessibleText("Severity");
        filter.valueProperty().addListener((o, was, now) -> refilter());
        search.setPromptText("Search alerts, addresses, rule ids");
        search.setAccessibleText("Search alerts");
        search.setPrefWidth(300);
        search.textProperty().addListener((o, was, now) -> refilter());
        search.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ESCAPE && !search.getText().isEmpty()) {
                search.clear();
                e.consume();
            }
        });
        HBox filters = new HBox(12, filter, search);
        filters.setAlignment(Pos.CENTER_LEFT);
        filters.getStyleClass().add("ts-ids-filters");

        buildTable();
        VBox.setVgrow(table, Priority.ALWAYS);
        VBox tableBox = new VBox(table);
        tableBox.setMinSize(0, 0);
        HBox.setHgrow(tableBox, Priority.ALWAYS);
        ScrollPane detailScroll = new ScrollPane(detail);
        detailScroll.setFitToWidth(true);
        detailScroll.getStyleClass().add("ts-ids-detail-scroll");
        detail.getStyleClass().add("ts-ids-detail");
        drawer.setContent(detailScroll);
        drawer.openProperty().addListener((o, was, open) -> {
            if (!open && selectedKey != null && !syncing) {
                select(null);
            }
        });
        HBox withDrawer = new HBox(tableBox, drawer);
        withDrawer.setMinSize(0, 0);
        VBox.setVgrow(withDrawer, Priority.ALWAYS);
        alertsPage = new VBox(note, tiles, filters, withDrawer);
        alertsPage.setMinSize(0, 0);

        rulesBox.getStyleClass().add("ts-ids-rules");
        rulesPage = new ScrollPane(rulesBox);
        rulesPage.setFitToWidth(true);
        rulesPage.getStyleClass().add("ts-ids-rules-scroll");

        pageHost.getChildren().setAll(alertsPage);
        root.setTop(toolbar);
        root.setCenter(pageHost);
        root.getStyleClass().add("ts-ids");
        root.getStylesheets().add(Objects.requireNonNull(IdsView.class.getResource("ids.css")).toExternalForm());
        root.setMinSize(0, 0);
        showPlaceholder();
    }

    @Override
    public String id() {
        return ViewIds.IDS;
    }

    @Override
    public String title() {
        return "Intrusion detection";
    }

    @Override
    public Node node() {
        return root;
    }

    @Override
    public void onShown() {
        if (adapter.getItems().isEmpty()) {
            work.run(service::interfaces, list -> {
                adapter.getItems().setAll(list.stream().filter(CaptureInterface::up).toList());
                adapter.getItems().stream().filter(CaptureInterface::carriesDefaultRoute).findFirst()
                        .or(() -> adapter.getItems().stream().findFirst())
                        .ifPresent(adapter::setValue);
            }, problem -> {
                startStop.setDisable(true);
                Tips.install(startStop, problem.message());
            });
        }
        refreshRules();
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
        IdsService.Session running = session;
        if (running != null && running.running()) {
            Thread.ofVirtual().start(running::stop);
        }
        work.close();
    }

    // Sessions ------------------------------------------------------------------------------------

    private void startOrStop() {
        if (session != null && session.running()) {
            IdsService.Session running = session;
            startStop.setDisable(true);
            work.run(running::stop, () -> startStop.setDisable(false));
            return;
        }
        CaptureInterface chosen = adapter.getValue();
        if (chosen == null) {
            ui.toasts().warning("Choose a network adapter to watch.");
            return;
        }
        begin(() -> service.watch(chosen.id(), listener()));
    }

    private void chooseFile() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Analyse a capture file");
        chooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Capture files (*.pcap, *.pcapng)", "*.pcap", "*.pcapng", "*.cap"),
                new FileChooser.ExtensionFilter("All files", "*.*"));
        File file = chooser.showOpenDialog(window());
        if (file != null) {
            analyse(file.toPath());
        }
    }

    void analyse(Path file) {
        begin(() -> service.analyze(file, listener()));
    }

    private interface Starter {
        IdsService.Session start() throws IdsException;
    }

    private void begin(Starter starter) {
        alerts.clear();
        select(null);
        startStop.setDisable(true);
        analyse.setDisable(true);
        work.run(starter::start, started -> {
            session = started;
            showRunning(true);
            showStats(started.stats());
            showPlaceholder();
        }, problem -> {
            showRunning(false);
            UiWork.toast(ui.toasts(), problem);
        });
    }

    private IdsService.Listener listener() {
        return new IdsService.Listener() {
            @Override
            public void alert(IdsAlert alert) {
                Fx.run(() -> upsert(alert));
            }

            @Override
            public void stats(IdsStats s) {
                Fx.run(() -> showStats(s));
            }

            @Override
            public void stopped(IdsException problem) {
                Fx.run(() -> {
                    showRunning(false);
                    if (problem != null) {
                        UiWork.toast(ui.toasts(), Problem.of(problem));
                    } else if (stats != null && !stats.live()) {
                        ui.toasts().success("Analysed " + Formats.plural(stats.packets(), "packet", "packets") + " of "
                                + stats.source() + ": " + Formats.plural(alerts.size(), "alert", "alerts"));
                    }
                    showPlaceholder();
                });
            }
        };
    }

    private void showRunning(boolean running) {
        if (disposed) {
            return;
        }
        Buttons.asStop(startStop, running && session != null && session.stats().live(), "Start watching", Icon.PLAY);
        startStop.setDisable(running && session != null && !session.stats().live());
        analyse.setDisable(running);
        adapter.setDisable(running);
        if (!running) {
            StateMark.update(status, StateMark.Kind.IDLE, stats == null ? "Not watching"
                    : (stats.live() ? "Stopped" : "Analysed " + stats.source()) + " · "
                    + Formats.plural(stats.packets(), "packet", "packets"));
        }
    }

    void showStats(IdsStats s) {
        if (disposed) {
            return;
        }
        stats = s;
        packetsTile.setValue(Formats.count(s.packets()));
        packetsTile.setDelta(Formats.bytes(s.bytes()));
        rateTile.setValue(Formats.count(Math.round(s.packetsPerSecond())));
        rateTile.setDelta(s.live() ? "on " + s.source() : "from " + s.source());
        alertsTile.setValue(Formats.count(alerts.size()));
        long high = alerts.stream().filter(a -> a.severity() == IdsAlert.Severity.HIGH).count();
        highTile.setValue(Formats.count(high));
        highTile.setDelta(high == 0 ? "none" : "look at these first");
        rulesTile.setValue(Formats.count(s.rules()));
        rulesTile.setDelta(service.detectors().stream().filter(Detector::enabled).count() + " detectors");
        if (s.running()) {
            StateMark.update(status, StateMark.Kind.ACTIVE, (s.live() ? "Watching " : "Analysing ") + s.source() + " since "
                    + Formats.time(s.since(), zone));
        }
    }

    // Alerts --------------------------------------------------------------------------------------

    void upsert(IdsAlert alert) {
        if (disposed) {
            return;
        }
        int index = -1;
        for (int i = 0; i < alerts.size(); i++) {
            if (alerts.get(i).key().equals(alert.key())) {
                index = i;
                break;
            }
        }
        syncing = true;
        try {
            if (index >= 0) {
                alerts.set(index, alert);
            } else {
                alerts.add(alert);
            }
            if (selectedKey != null) {
                filtered.stream().filter(a -> a.key().equals(selectedKey)).findFirst()
                        .ifPresent(a -> table.getSelectionModel().select(a));
            }
        } finally {
            syncing = false;
        }
        alertsTile.setValue(Formats.count(alerts.size()));
        export.setDisable(alerts.isEmpty());
        if (alert.key().equals(selectedKey)) {
            showDetail(alert);
        }
        if (stats != null) {
            showStats(stats);
        }
    }

    private void refilter() {
        String q = search.getText() == null ? "" : search.getText().strip().toLowerCase(Locale.ROOT);
        Filter f = filter.getValue();
        filtered.setPredicate(a -> f.accepts(a) && (q.isEmpty()
                || a.signature().toLowerCase(Locale.ROOT).contains(q) || a.source().contains(q)
                || a.destination().contains(q) || Long.toString(a.sid()).equals(q)
                || a.category().toLowerCase(Locale.ROOT).contains(q) || a.protocol().toLowerCase(Locale.ROOT).contains(q)));
        showPlaceholder();
    }

    private void buildTable() {
        table.getStyleClass().add("ts-ids-table");
        TableColumn<IdsAlert, IdsAlert.Severity> severity = Tables.graphic("Severity", IdsAlert::severity,
                s -> Chip.table(IdsWords.variant(s), s.label()), 120);
        severity.setComparator(Comparator.comparing(s -> -s.ordinal()));
        severity.setMinWidth(120);
        TableColumn<IdsAlert, java.time.Instant> last = Tables.numeric("Last seen", IdsAlert::lastSeen,
                at -> Formats.timeSeconds(at, zone), 10);
        TableColumn<IdsAlert, String> signature = Tables.text("Alert", IdsAlert::signature, 380);
        TableColumn<IdsAlert, String> source = Tables.mono("Source", a -> IdsWords.endpoint(a.source(), a.sourcePort()), 21);
        TableColumn<IdsAlert, String> destination = Tables.mono("Destination",
                a -> IdsWords.endpoint(a.destination(), a.destinationPort()), 21);
        TableColumn<IdsAlert, String> protocol = Tables.text("Protocol", IdsAlert::protocol, 80);
        TableColumn<IdsAlert, Number> count = Tables.number("Count", IdsAlert::count, 6);
        TableColumn<IdsAlert, String> category = Tables.text("Category", IdsAlert::category, 200);
        table.getColumns().setAll(List.of(severity, last, signature, source, destination, protocol, count, category));
        severity.setSortType(TableColumn.SortType.DESCENDING);
        last.setSortType(TableColumn.SortType.DESCENDING);
        table.getSortOrder().setAll(List.of(severity, last));
        SortedList<IdsAlert> sorted = new SortedList<>(filtered);
        sorted.comparatorProperty().bind(table.comparatorProperty());
        table.setItems(sorted);
        table.setAccessibleText("Alerts");
        table.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> {
            if (!syncing) {
                select(now == null ? null : now.key());
            }
        });
    }

    private void showPlaceholder() {
        boolean running = session != null && session.running();
        if (alerts.isEmpty() && !running) {
            EmptyState empty = new EmptyState(Icon.SHIELD, IdsWords.EMPTY_TITLE, IdsWords.EMPTY_BODY);
            empty.setPrimaryAction("Start watching", this::startOrStop);
            Button file = Buttons.secondary("Analyse a capture file");
            file.setOnAction(e -> chooseFile());
            empty.addButton(file);
            Tables.placeholder(table, empty);
        } else if (alerts.isEmpty()) {
            Tables.placeholder(table, new EmptyState(Icon.SHIELD, IdsWords.QUIET_TITLE, IdsWords.QUIET_BODY));
        } else {
            Tables.placeholder(table, new EmptyState(Icon.SEARCH, "No alert matches",
                    "Choose another severity or clear the search."));
        }
    }

    void select(String key) {
        selectedKey = key;
        if (key == null) {
            syncing = true;
            table.getSelectionModel().clearSelection();
            drawer.setOpen(false);
            syncing = false;
            return;
        }
        alerts.stream().filter(a -> a.key().equals(key)).findFirst().ifPresent(a -> {
            showDetail(a);
            syncing = true;
            table.getSelectionModel().select(a);
            drawer.setOpen(true);
            syncing = false;
        });
    }

    private void showDetail(IdsAlert a) {
        drawer.setTitle(a.signature());
        detail.getChildren().clear();
        HBox chips = new HBox(8, new Chip(IdsWords.variant(a.severity()), a.severity().label()),
                label(a.category(), "ts-caption"));
        chips.setAlignment(Pos.CENTER_LEFT);
        detail.getChildren().add(chips);
        Label route = label(IdsWords.endpoint(a.source(), a.sourcePort())
                + (a.destination().isEmpty() && a.destinationPort() < 0 ? ""
                : "  →  " + IdsWords.endpoint(a.destination(), a.destinationPort())), "ts-mono");
        route.setWrapText(true);
        detail.getChildren().add(route);
        detail.getChildren().add(label(a.protocol() + " · " + (a.count() == 1 ? "seen once at "
                + Formats.dateTime(a.firstSeen(), zone) : "seen " + Formats.count(a.count()) + " times, first "
                + Formats.dateTime(a.firstSeen(), zone) + ", last " + Formats.timeSeconds(a.lastSeen(), zone))
                + " · " + (a.origin() == IdsAlert.Origin.RULE ? "rule " + a.sid() : "detector " + a.sid()), "ts-caption"));

        if (!a.evidence().isEmpty()) {
            detail.getChildren().add(section("What was seen"));
            Label evidence = label(a.evidence(), "ts-mono");
            evidence.setWrapText(true);
            evidence.getStyleClass().add("ts-ids-evidence");
            evidence.setMaxWidth(Double.MAX_VALUE);
            detail.getChildren().add(evidence);
            if (a.evidence().contains("••••")) {
                Label masked = label("Passwords, cookies and tokens are masked: TerraScope shows that one "
                        + "crossed the network, never what it was.", "ts-caption");
                masked.setWrapText(true);
                detail.getChildren().add(masked);
            }
        }
        if (!a.advice().isEmpty()) {
            detail.getChildren().add(section("What to do"));
            Label advice = label(a.advice(), "ts-body");
            advice.setWrapText(true);
            detail.getChildren().add(advice);
        }
        detail.getChildren().add(section(a.origin() == IdsAlert.Origin.RULE ? "The rule" : "How it was found"));
        Label rule = label(a.rule(), a.origin() == IdsAlert.Origin.RULE ? "ts-mono" : "ts-body");
        rule.setWrapText(true);
        if (a.origin() == IdsAlert.Origin.RULE) {
            rule.getStyleClass().add("ts-ids-evidence");
        }
        rule.setMaxWidth(Double.MAX_VALUE);
        detail.getChildren().add(rule);

        boolean muted = service.muted(a.sid());
        Button mute = Buttons.secondary(muted ? "Unmute this alert" : "Mute this alert");
        Tips.install(mute, muted ? "Raise this alert again" : "Stop raising this alert (signature " + a.sid()
                + ") until TerraScope restarts");
        mute.setOnAction(e -> {
            service.mute(a.sid(), !muted);
            ui.toasts().info(muted ? "Alert " + a.sid() + " will be raised again" : "Alert " + a.sid() + " muted");
            showDetail(a);
        });
        HBox actions = new HBox(8, mute);
        if (a.origin() == IdsAlert.Origin.RULE) {
            Button copy = Buttons.withIcon(Buttons.ghost("Copy rule"), Icon.COPY);
            copy.setOnAction(e -> {
                ClipboardContent content = new ClipboardContent();
                content.putString(a.rule());
                Clipboard.getSystemClipboard().setContent(content);
                ui.toasts().info("Copied the rule");
            });
            actions.getChildren().add(copy);
        }
        detail.getChildren().add(actions);
    }

    // Rules ---------------------------------------------------------------------------------------

    private void refreshRules() {
        work.run(() -> new Object[]{service.ruleSets(), service.detectors()}, loaded -> {
            @SuppressWarnings("unchecked")
            List<RuleSet> sets = (List<RuleSet>) loaded[0];
            @SuppressWarnings("unchecked")
            List<Detector> detectors = (List<Detector>) loaded[1];
            showRules(sets, detectors);
        });
    }

    private void showRules(List<RuleSet> sets, List<Detector> detectors) {
        rulesBox.getChildren().clear();
        Card setsCard = new Card("Rule sets");
        Button importButton = Buttons.withIcon(Buttons.secondary("Import rules file…"), Icon.PLUS);
        importButton.setOnAction(e -> importRules());
        setsCard.setActions(importButton);
        VBox setRows = new VBox(14);
        Label help = label(IdsWords.IMPORT_HELP, "ts-caption");
        help.setWrapText(true);
        setRows.getChildren().add(help);
        int total = 0;
        for (RuleSet set : sets) {
            if (set.enabled()) {
                total += set.rules();
            }
            setRows.getChildren().add(ruleSetRow(set));
        }
        setsCard.setContent(setRows);
        setsCard.setTitle("Rule sets · " + Formats.count(total) + " rules in use");

        Card detectorsCard = new Card("Behavioural detectors");
        VBox detectorRows = new VBox(14);
        for (Detector d : detectors) {
            Switch on = new Switch(d.enabled());
            on.setAccessibleText(d.name());
            on.selectedProperty().addListener((o, was, now) -> work.run(() -> service.setDetectorEnabled(d.id(), now),
                    () -> ui.toasts().info(d.name() + (now ? " on" : " off"))));
            Label name = label(d.name(), "ts-body-strong");
            Label description = label(d.description(), "ts-caption");
            description.setWrapText(true);
            VBox words = new VBox(2, name, description);
            HBox.setHgrow(words, Priority.ALWAYS);
            words.setMinWidth(0);
            HBox row = new HBox(16, words, on);
            row.setAlignment(Pos.CENTER_LEFT);
            detectorRows.getChildren().add(row);
        }
        detectorsCard.setContent(detectorRows);
        rulesBox.getChildren().setAll(setsCard, detectorsCard);
    }

    private Node ruleSetRow(RuleSet set) {
        Switch on = new Switch(set.enabled());
        on.setAccessibleText(set.name());
        on.selectedProperty().addListener((o, was, now) -> work.run(() -> service.setRuleSetEnabled(set.id(), now),
                this::refreshRules));
        Label name = label(set.name(), "ts-body-strong");
        Label counts = label(Formats.plural(set.rules(), "rule", "rules") + " TerraScope runs"
                + (set.skippedCount() == 0 ? "" : " · " + Formats.count(set.skippedCount()) + " skipped")
                + (set.builtIn() ? " · built in" : ""), "ts-caption");
        VBox words = new VBox(2, name, counts);
        HBox.setHgrow(words, Priority.ALWAYS);
        words.setMinWidth(0);
        HBox row = new HBox(16, words);
        row.setAlignment(Pos.CENTER_LEFT);
        if (!set.builtIn()) {
            Button remove = Buttons.ghost("Remove");
            remove.setOnAction(e -> work.run(() -> service.removeRuleSet(set.id()), () -> {
                ui.toasts().info("Removed " + set.name());
                refreshRules();
            }));
            row.getChildren().add(remove);
        }
        row.getChildren().add(on);
        VBox box = new VBox(6, row);
        if (!set.skipped().isEmpty()) {
            VBox list = new VBox(2);
            list.setVisible(false);
            list.setManaged(false);
            for (RuleSet.Skipped s : set.skipped()) {
                list.getChildren().add(label("line " + s.line() + (s.sid() > 0 ? " · sid " + s.sid() : "") + " · "
                        + s.reason(), "ts-caption"));
            }
            if (set.skippedCount() > set.skipped().size()) {
                list.getChildren().add(label("and " + Formats.count(set.skippedCount() - set.skipped().size())
                        + " more", "ts-caption"));
            }
            Hyperlink toggle = new Hyperlink("Show skipped rules");
            toggle.setOnAction(e -> {
                boolean show = !list.isVisible();
                list.setVisible(show);
                list.setManaged(show);
                toggle.setText(show ? "Hide skipped rules" : "Show skipped rules");
            });
            box.getChildren().addAll(toggle, list);
        }
        return box;
    }

    private void importRules() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Import Suricata rules");
        chooser.getExtensionFilters().addAll(new FileChooser.ExtensionFilter("Rules files (*.rules)", "*.rules"),
                new FileChooser.ExtensionFilter("All files", "*.*"));
        File file = chooser.showOpenDialog(window());
        if (file == null) {
            return;
        }
        work.run(() -> service.importRules(file.toPath()), set -> {
            ui.toasts().success("Imported " + Formats.plural(set.rules(), "rule", "rules") + " from " + set.name()
                    + (set.skippedCount() == 0 ? "" : "; " + Formats.count(set.skippedCount()) + " skipped"));
            refreshRules();
        });
    }

    // Export --------------------------------------------------------------------------------------

    private void exportAlerts() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Export alerts");
        FileChooser.ExtensionFilter json = new FileChooser.ExtensionFilter("JSON file (*.json)", "*.json");
        FileChooser.ExtensionFilter csv = new FileChooser.ExtensionFilter("CSV file (*.csv)", "*.csv");
        chooser.getExtensionFilters().addAll(json, csv);
        chooser.setInitialFileName("terrascope-alerts.json");
        File file = chooser.showSaveDialog(window());
        if (file == null) {
            return;
        }
        boolean asCsv = file.getName().toLowerCase(Locale.ROOT).endsWith(".csv");
        List<IdsAlert> snapshot = new ArrayList<>(alerts);
        String text = asCsv ? csv(snapshot) : json(snapshot);
        work.run(() -> Files.writeString(file.toPath(), text, StandardCharsets.UTF_8),
                () -> ui.toasts().success("Saved " + Formats.plural(snapshot.size(), "alert", "alerts") + " to " + file.getName()));
    }

    static String json(List<IdsAlert> list) {
        JsonArray array = new JsonArray();
        for (IdsAlert a : list) {
            JsonObject o = new JsonObject();
            o.addProperty("severity", a.severity().label());
            o.addProperty("signature", a.signature());
            o.addProperty("sid", a.sid());
            o.addProperty("origin", a.origin().name().toLowerCase(Locale.ROOT));
            o.addProperty("category", a.category());
            o.addProperty("protocol", a.protocol());
            o.addProperty("source", IdsWords.endpoint(a.source(), a.sourcePort()));
            o.addProperty("destination", IdsWords.endpoint(a.destination(), a.destinationPort()));
            o.addProperty("firstSeen", a.firstSeen().toString());
            o.addProperty("lastSeen", a.lastSeen().toString());
            o.addProperty("count", a.count());
            o.addProperty("evidence", a.evidence());
            o.addProperty("rule", a.rule());
            o.addProperty("advice", a.advice());
            array.add(o);
        }
        JsonObject root = new JsonObject();
        root.addProperty("format", "terrascope-ids-alerts");
        root.addProperty("version", 1);
        root.add("alerts", array);
        return new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root) + "\n";
    }

    static String csv(List<IdsAlert> list) {
        StringBuilder out = new StringBuilder("severity,last_seen,first_seen,count,sid,signature,category,protocol,source,destination\n");
        for (IdsAlert a : list) {
            out.append(String.join(",", a.severity().label(), a.lastSeen().toString(), a.firstSeen().toString(),
                    Long.toString(a.count()), Long.toString(a.sid()), quote(a.signature()), quote(a.category()),
                    a.protocol(), quote(IdsWords.endpoint(a.source(), a.sourcePort())),
                    quote(IdsWords.endpoint(a.destination(), a.destinationPort())))).append('\n');
        }
        return out.toString();
    }

    private static String quote(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    // Helpers -------------------------------------------------------------------------------------

    private void showPage(Page page) {
        pageHost.getChildren().setAll(page == Page.RULES ? rulesPage : alertsPage);
        if (page == Page.RULES) {
            refreshRules();
        }
    }

    private Window window() {
        return root.getScene() == null ? null : root.getScene().getWindow();
    }

    private static Label label(String text, String style) {
        Label l = new Label(text);
        l.getStyleClass().add(style);
        l.setMinWidth(0);
        return l;
    }

    private static Label section(String text) {
        Label l = new Label(text.toUpperCase(Locale.ROOT));
        l.getStyleClass().add("ts-label");
        return l;
    }

    // For tests -----------------------------------------------------------------------------------

    List<IdsAlert> shownAlerts() {
        return List.copyOf(table.getItems());
    }

    IdsService.Session session() {
        return session;
    }

    void page(Page page) {
        pages.setValue(page);
    }

    void severity(Filter f) {
        filter.setValue(f);
    }

    void search(String text) {
        search.setText(text);
    }

    void start() {
        startOrStop();
    }

    boolean drawerOpen() {
        return drawer.isOpen();
    }

    String selectedKey() {
        return selectedKey;
    }

    List<String> detailTexts() {
        List<String> out = new ArrayList<>();
        collect(detail, out);
        return out;
    }

    List<String> rulesTexts() {
        List<String> out = new ArrayList<>();
        collect(rulesBox, out);
        return out;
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
