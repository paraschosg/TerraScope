package com.terrascope.ui.nearby;

import com.terrascope.core.Events.SettingsChanged;
import com.terrascope.core.Fx;
import com.terrascope.core.Subscription;
import com.terrascope.fx3d.SignalScene;
import com.terrascope.model.Availability;
import com.terrascope.model.wifi.WifiAccessPoint;
import com.terrascope.model.wifi.WifiBand;
import com.terrascope.model.wifi.WifiFinding;
import com.terrascope.model.wifi.WifiNetwork;
import com.terrascope.model.wifi.WifiSurvey;
import com.terrascope.ui.kit.Banner;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.Card;
import com.terrascope.ui.kit.Chip;
import com.terrascope.ui.kit.Drawer;
import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Glyph;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Icons;
import com.terrascope.ui.kit.Problem;
import com.terrascope.ui.kit.SegmentedControl;
import com.terrascope.ui.kit.StateMark;
import com.terrascope.ui.kit.StatePane;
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
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Nearby networks (DESIGN §F9): a passive survey of the Wi-Fi networks this computer's adapter
 * hears. Toolbar with Rescan, the auto-refresh switch (off by default) and the adapter's state;
 * a note that TerraScope only listens; a dense, sortable table of networks whose radios unfold
 * under them; the channel congestion of a band with a recommendation; the signal map (3D); and a
 * detail drawer for the selected network. Networks not heard any more stay listed with their last
 * time for ten minutes.
 */
public final class NearbyView implements View, CommandTarget {

    static final double DRAWER_WIDTH = 340;
    static final Duration AUTO_REFRESH = Duration.seconds(10);
    /** How often the experimental signal-activity readout samples the connected link. */
    static final Duration SIGNAL_SAMPLE = Duration.seconds(1);
    static final double BOTTOM_HEIGHT = 300;
    static final double BOTTOM_MAX = 384;
    /** Below this table width the Vendor and Last seen columns step aside. */
    static final double NARROW_TABLE = 820;
    static final double MAP_WIDTH = 400;

    private final UiContext ui;
    private final UiWork.Scope work;
    private final List<Subscription> subscriptions = new ArrayList<>();
    private final SignalScene scene = new SignalScene();
    private final BorderPane root = new BorderPane();
    private final StatePane body = new StatePane();
    private final Button rescan = Buttons.withIcon(Buttons.primary("Rescan"), Icon.REFRESH_CW);
    private final Switch autoRefresh = new Switch(false);
    private final Label adapterState = StateMark.label(StateMark.Kind.IDLE, "Checking the Wi-Fi adapter");
    private final Label summary = new Label();
    private final Label recorded = new Label();
    private final TableView<NearbyModel.Row> table = Tables.dense(new TableView<>());
    private final ObservableList<NearbyModel.Row> rows = FXCollections.observableArrayList();
    private final Map<NearbyModel.SortKey, TableColumn<NearbyModel.Row, ?>> columns =
            new EnumMap<>(NearbyModel.SortKey.class);
    private final Drawer drawer = new Drawer(Side.RIGHT, DRAWER_WIDTH, "", null);
    private final SignalActivityPane signalPane = new SignalActivityPane();
    private final Timeline signalSampler;
    private final Card channelsCard = new Card("Channels");
    private final Card mapCard = new Card("Signal map");
    private final SegmentedControl<WifiBand> bandControl;
    private final CongestionChart chart = new CongestionChart();
    private final Label recommendation = new Label();
    private final Timeline refresher;
    private final NearbyModel model = new NearbyModel();
    private final Set<String> expanded = new HashSet<>();

    private NearbyModel.SortKey sortKey = NearbyModel.SortKey.SIGNAL;
    private boolean ascending;
    private String selectedId;
    private Availability availability;
    private UiWork.Handle surveying;
    private boolean shown;
    private boolean loadedOnce;
    private boolean syncing;
    private boolean disposed;

    public NearbyView(UiContext ui) {
        this.ui = Objects.requireNonNull(ui);
        this.work = new UiWork.Scope(ui.toasts());

        rescan.setOnAction(e -> survey(false));
        Tips.install(rescan, "Listen again for nearby networks");
        autoRefresh.setAccessibleText("Auto-refresh every 10 seconds");
        Label autoLabel = new Label("Auto-refresh every 10 s");
        autoLabel.setMinWidth(Region.USE_PREF_SIZE);
        autoLabel.setLabelFor(autoRefresh);
        autoRefresh.selectedProperty().addListener((o, was, on) -> applyAutoRefresh());
        autoRefresh.setMinWidth(Region.USE_PREF_SIZE);
        adapterState.setMinWidth(0);
        summary.getStyleClass().add("ts-caption");
        summary.setMinWidth(0);
        recorded.getStyleClass().add("ts-caption");
        recorded.setMinWidth(Region.USE_PREF_SIZE);
        HBox toolbar = Toolbars.ruledBar(rescan, Toolbars.separator(), autoLabel, autoRefresh, Toolbars.separator(),
                adapterState, Toolbars.spacer(), summary, Toolbars.separator(), recorded);

        Banner listens = new Banner(Tone.INFO, NearbyWords.LISTENS_ONLY);
        listens.getStyleClass().add("ts-nearby-note");

        buildTable();
        bandControl = new SegmentedControl<>(List.of(WifiBand.GHZ_2_4, WifiBand.GHZ_5, WifiBand.GHZ_6),
                WifiBand::label, WifiBand.GHZ_2_4);
        bandControl.setAccessibleText("Band of the channel chart");
        bandControl.valueProperty().addListener((o, was, now) -> showChannels());
        channelsCard.setActions(bandControl);
        recommendation.getStyleClass().add("ts-body");
        recommendation.setWrapText(true);
        recommendation.setMinHeight(Region.USE_PREF_SIZE);
        ScrollPane chartScroll = new ScrollPane(chart);
        chartScroll.setFitToWidth(true);
        chartScroll.getStyleClass().add("ts-nearby-chart-scroll");
        VBox.setVgrow(chartScroll, Priority.ALWAYS);
        VBox channels = new VBox(8, chartScroll, recommendation);
        channelsCard.setContent(channels);

        Node map = scene.node();
        if (map instanceof Region region) {
            region.setMinSize(0, 0);
            region.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
        }
        StackPane mapHost = new StackPane(map);
        mapHost.getStyleClass().add("ts-nearby-map");
        mapHost.setMinSize(0, 0);
        VBox.setVgrow(mapHost, Priority.ALWAYS);
        VBox mapContent = new VBox(8, mapHost, mapKey());
        mapCard.setContent(mapContent);
        mapCard.setPrefWidth(MAP_WIDTH);
        mapCard.setMinWidth(300);
        HBox.setHgrow(channelsCard, Priority.ALWAYS);
        channelsCard.setMinWidth(0);
        HBox bottom = new HBox(16, channelsCard, mapCard);
        bottom.getStyleClass().add("ts-nearby-bottom");
        bottom.setMinHeight(BOTTOM_HEIGHT);
        bottom.setPrefHeight(BOTTOM_HEIGHT);
        bottom.setMaxHeight(BOTTOM_HEIGHT);
        // Taller windows give the chart room for every 2.4 GHz channel without scrolling.
        root.heightProperty().addListener((o, was, now) -> {
            double height = Math.clamp(now.doubleValue() * 0.5, BOTTOM_HEIGHT, BOTTOM_MAX);
            bottom.setMinHeight(height);
            bottom.setPrefHeight(height);
            bottom.setMaxHeight(height);
        });

        VBox.setVgrow(table, Priority.ALWAYS);
        VBox main = new VBox(listens, table, bottom);
        main.getStyleClass().add("ts-nearby-main");
        main.setMinSize(0, 0);
        HBox.setHgrow(main, Priority.ALWAYS);
        HBox withDrawer = new HBox(main, drawer);
        withDrawer.setMinSize(0, 0);
        body.setContent(withDrawer);

        root.setTop(toolbar);
        root.setCenter(body);
        root.getStyleClass().add("ts-nearby");
        root.getStylesheets().add(Objects.requireNonNull(NearbyView.class.getResource("nearby.css")).toExternalForm());
        root.setMinSize(0, 0);

        drawer.openProperty().addListener((o, was, open) -> {
            if (!open && selectedId != null && !syncing) {
                select(null);
            }
        });
        scene.setOnNetworkSelected(this::select);
        scene.setReducedMotion(ui.app().settings().current().reducedMotion());
        refresher = new Timeline(new KeyFrame(AUTO_REFRESH, e -> survey(true)));
        refresher.setCycleCount(Animation.INDEFINITE);
        signalSampler = new Timeline(new KeyFrame(SIGNAL_SAMPLE, e -> sampleSignal()));
        signalSampler.setCycleCount(Animation.INDEFINITE);
        signalPane.setOnWatch(on -> {
            if (on) {
                signalSampler.playFromStart();
            } else {
                signalSampler.stop();
            }
        });
        showRecording(ui.app().settings().current().recordWifi());
        subscriptions.add(ui.app().events().subscribe(SettingsChanged.class, Fx.on(changed -> {
            scene.setReducedMotion(changed.settings().reducedMotion());
            showRecording(changed.settings().recordWifi());
        })));
        body.showLoading("Listening for nearby networks");
    }

    @Override
    public String id() {
        return ViewIds.NEARBY;
    }

    @Override
    public String title() {
        return "Nearby networks";
    }

    @Override
    public Node node() {
        return root;
    }

    @Override
    public void onShown() {
        shown = true;
        scene.play();
        if (!loadedOnce) {
            survey(false);
        }
        applyAutoRefresh();
    }

    @Override
    public void onHidden() {
        shown = false;
        scene.pause();
        refresher.stop();
        stopSignal();
    }

    @Override
    public boolean handle(Command command) {
        if (command == Command.CLOSE && (drawer.isOpen() || selectedId != null)) {
            select(null);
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
        shown = false;
        refresher.stop();
        stopSignal();
        work.close();
        subscriptions.forEach(Subscription::close);
        subscriptions.clear();
        scene.dispose();
    }

    // For tests and shots ------------------------------------------------------------------------

    NearbyModel model() {
        return model;
    }

    boolean loaded() {
        return loadedOnce && !busy();
    }

    boolean busy() {
        return surveying != null && !surveying.done();
    }

    StatePane body() {
        return body;
    }

    TableView<NearbyModel.Row> table() {
        return table;
    }

    String selectedId() {
        return selectedId;
    }

    boolean drawerOpen() {
        return drawer.isOpen();
    }

    Switch autoRefreshSwitch() {
        return autoRefresh;
    }

    boolean autoRefreshRunning() {
        return refresher.getStatus() == Animation.Status.RUNNING;
    }

    SignalScene scene() {
        return scene;
    }

    CongestionChart chart() {
        return chart;
    }

    String recommendationText() {
        return recommendation.getText();
    }

    SegmentedControl<WifiBand> bandControl() {
        return bandControl;
    }

    Availability availability() {
        return availability;
    }

    /** Opens or closes the radios of a network in the table. */
    void toggleExpanded(String networkId) {
        if (!expanded.remove(networkId)) {
            expanded.add(networkId);
        }
        refreshRows();
    }

    /** Sorts the table by a column. */
    void sortBy(NearbyModel.SortKey key, boolean up) {
        TableColumn<NearbyModel.Row, ?> column = columns.get(key);
        column.setSortType(up ? TableColumn.SortType.ASCENDING : TableColumn.SortType.DESCENDING);
        table.getSortOrder().setAll(List.of(column));
    }

    // Surveys -----------------------------------------------------------------------------------

    private record Outcome(Availability availability, WifiSurvey survey) {
    }

    /** @param quiet an auto-refresh: no loading state, failures only in the state line */
    void survey(boolean quiet) {
        if (disposed || busy()) {
            return;
        }
        rescan.setDisable(true);
        rescan.setText("Listening…");
        if (!loadedOnce) {
            body.showLoading("Listening for nearby networks");
        }
        var wireless = ui.app().wireless();
        surveying = work.run(() -> {
            Availability now = wireless.availability();
            if (!now.available()) {
                return new Outcome(now, null);
            }
            return new Outcome(now, wireless.survey());
        }, this::apply, problem -> failed(problem, quiet));
    }

    private void apply(Outcome outcome) {
        rescan.setDisable(false);
        rescan.setText("Rescan");
        availability = outcome.availability();
        loadedOnce = true;
        if (outcome.survey() == null) {
            showUnavailable(outcome.availability());
            return;
        }
        StateMark.update(adapterState, StateMark.Kind.ON, outcome.availability().title());
        model.accept(outcome.survey());
        WifiSurvey survey = outcome.survey();
        summary.setText(NearbyWords.summary(survey.networks().size(), survey.accessPointCount()) + " · "
                + Formats.timeSeconds(survey.takenAt(), ui.clock().getZone()));
        Tips.install(summary, "Last listened at " + Formats.timeSeconds(survey.takenAt(), ui.clock().getZone()));
        if (model.isEmpty()) {
            EmptyState empty = new EmptyState(Icon.WIFI, "No networks heard",
                    "Your Wi-Fi adapter is listening but heard no networks. " + NearbyWords.LOCATION_HINT);
            empty.setAction("Rescan", () -> survey(false));
            body.showEmpty(empty);
        } else {
            body.showContent();
        }
        if (bandControl.getValue() == WifiBand.GHZ_2_4 && survey.accessPointsOn(WifiBand.GHZ_2_4) == 0
                && survey.accessPointsOn(WifiBand.GHZ_5) > 0) {
            bandControl.setValue(WifiBand.GHZ_5);
        }
        refreshRows();
        scene.setNetworks(model.heardNow());
        showChannels();
        if (selectedId != null && model.entry(selectedId).isEmpty()) {
            select(null);
        } else if (selectedId != null) {
            showDetail(selectedId);
            scene.select(selectedId);
        }
    }

    private void failed(Problem problem, boolean quiet) {
        rescan.setDisable(false);
        rescan.setText("Rescan");
        StateMark.update(adapterState, StateMark.Kind.PROBLEM, problem.message());
        if (!loadedOnce || model.isEmpty()) {
            loadedOnce = true;
            EmptyState state = new EmptyState(Icon.WIFI_OFF, problem.message(), problem.advice());
            state.setAction("Check again", () -> survey(false));
            body.showEmpty(state);
        } else if (!quiet) {
            UiWork.toast(ui.toasts(), problem);
        }
    }

    private void showUnavailable(Availability unavailable) {
        StateMark.update(adapterState, StateMark.Kind.OFF, unavailable.title());
        summary.setText("");
        EmptyState state = new EmptyState(Icon.WIFI_OFF, unavailable.title(),
                join(unavailable.reason(), unavailable.advice()));
        state.setAction("Check again", () -> survey(false));
        body.showEmpty(state);
    }

    private void applyAutoRefresh() {
        if (autoRefresh.isSelected() && shown && !disposed) {
            refresher.play();
        } else {
            refresher.stop();
        }
    }

    private void showRecording(boolean on) {
        recorded.setText(on ? "Recorded to your account" : "Not recorded");
        Tips.install(recorded, on ? "Names, signal and security of nearby networks are kept in your account. "
                + "Switch it off in Account & Settings › Privacy & recording." : "Surveys are not kept in your account.");
        recorded.setGraphic(Icons.of(on ? Icon.EYE : Icon.LOCK));
    }

    // Table -------------------------------------------------------------------------------------

    private void buildTable() {
        TableColumn<NearbyModel.Row, NearbyModel.Row> network = Tables.graphic("Network", r -> r, this::networkCell, 230);
        TableColumn<NearbyModel.Row, NearbyModel.Row> security = Tables.graphic("Security", r -> r,
                NearbyView::securityCell, 118);
        TableColumn<NearbyModel.Row, NearbyModel.Row> signal = Tables.graphic("Signal", r -> r, NearbyView::signalCell,
                130);
        TableColumn<NearbyModel.Row, String> band = Tables.text("Band", r -> switch (r) {
            case NearbyModel.NetworkRow n -> NearbyWords.bands(n.entry().network());
            case NearbyModel.RadioRow a -> a.accessPoint().band().label();
        }, 92);
        TableColumn<NearbyModel.Row, String> channel = Tables.mono("Channel", r -> switch (r) {
            case NearbyModel.NetworkRow n -> NearbyWords.channels(n.entry().network());
            case NearbyModel.RadioRow a -> a.accessPoint().channel() + " · " + NearbyWords.width(a.accessPoint());
        }, 12);
        TableColumn<NearbyModel.Row, String> aps = Tables.mono("Access points", r -> switch (r) {
            case NearbyModel.NetworkRow n -> String.valueOf(n.entry().network().accessPoints().size());
            case NearbyModel.RadioRow a -> a.accessPoint().generation() > 0
                    ? "Wi-Fi " + a.accessPoint().generation() : a.accessPoint().standard();
        }, 6);
        aps.getStyleClass().add("ts-numeric");
        TableColumn<NearbyModel.Row, String> vendor = Tables.text("Vendor", r -> switch (r) {
            case NearbyModel.NetworkRow n -> NearbyWords.vendor(n.entry().network());
            case NearbyModel.RadioRow a -> a.accessPoint().vendor();
        }, 120);
        TableColumn<NearbyModel.Row, String> seen = Tables.text("Last seen", r -> r instanceof NearbyModel.NetworkRow n
                ? lastSeen(n.entry()) : "", 96);
        columns.put(NearbyModel.SortKey.NETWORK, network);
        columns.put(NearbyModel.SortKey.SECURITY, security);
        columns.put(NearbyModel.SortKey.SIGNAL, signal);
        columns.put(NearbyModel.SortKey.BAND, band);
        columns.put(NearbyModel.SortKey.CHANNEL, channel);
        columns.put(NearbyModel.SortKey.ACCESS_POINTS, aps);
        columns.put(NearbyModel.SortKey.VENDOR, vendor);
        columns.put(NearbyModel.SortKey.LAST_SEEN, seen);
        table.getColumns().setAll(List.of(network, security, signal, band, channel, aps, vendor, seen));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setItems(rows);
        table.setAccessibleText("Nearby networks");
        table.getStyleClass().add("ts-nearby-table");
        table.setSortPolicy(t -> {
            sortFromTable();
            return true;
        });
        signal.setSortType(TableColumn.SortType.DESCENDING);
        table.getSortOrder().setAll(List.of(signal));
        table.setRowFactory(t -> {
            TableRow<NearbyModel.Row> row = new TableRow<>() {
                @Override
                protected void updateItem(NearbyModel.Row item, boolean empty) {
                    super.updateItem(item, empty);
                    pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("radio"),
                            item instanceof NearbyModel.RadioRow);
                    pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("gone"),
                            item != null && !item.entry().heardNow());
                }
            };
            row.setOnMouseClicked(e -> {
                if (!row.isEmpty() && e.getClickCount() == 2 && row.getItem() instanceof NearbyModel.NetworkRow n
                        && n.entry().network().accessPoints().size() > 1) {
                    toggleExpanded(n.entry().id());
                }
            });
            return row;
        });
        table.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> {
            if (!syncing && now != null) {
                select(now.entry().id());
            }
        });
        table.setOnKeyPressed(e -> {
            NearbyModel.Row row = table.getSelectionModel().getSelectedItem();
            if (row == null) {
                return;
            }
            String id = row.entry().id();
            if (e.getCode() == KeyCode.RIGHT && !expanded.contains(id) && row.entry().network().accessPoints().size() > 1) {
                toggleExpanded(id);
                e.consume();
            } else if (e.getCode() == KeyCode.LEFT && expanded.contains(id)) {
                toggleExpanded(id);
                e.consume();
            }
        });
        Tables.placeholder(table, new Label("No networks heard."));
        network.setMinWidth(170);
        signal.setMinWidth(120);
        security.setMinWidth(112);
        table.widthProperty().addListener((o, was, now) -> {
            boolean wide = now.doubleValue() >= NARROW_TABLE;
            vendor.setVisible(wide);
            seen.setVisible(wide);
        });
    }

    private void sortFromTable() {
        if (!table.getSortOrder().isEmpty()) {
            TableColumn<NearbyModel.Row, ?> first = table.getSortOrder().getFirst();
            for (var entry : columns.entrySet()) {
                if (entry.getValue() == first) {
                    sortKey = entry.getKey();
                    ascending = first.getSortType() == TableColumn.SortType.ASCENDING;
                }
            }
        }
        refreshRows();
    }

    private void refreshRows() {
        syncing = true;
        try {
            expanded.retainAll(model.entries().stream().map(NearbyModel.Entry::id).toList());
            rows.setAll(model.rows(sortKey, ascending, expanded));
            selectRow(selectedId);
        } finally {
            syncing = false;
        }
    }

    private void selectRow(String id) {
        if (id == null) {
            table.getSelectionModel().clearSelection();
            return;
        }
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i) instanceof NearbyModel.NetworkRow n && n.entry().id().equals(id)) {
                table.getSelectionModel().clearAndSelect(i);
                return;
            }
        }
    }

    private Node networkCell(NearbyModel.Row row) {
        if (row instanceof NearbyModel.RadioRow radio) {
            Label bssid = new Label((radio.last() ? "└ " : "├ ") + Formats.mac(radio.accessPoint().bssid()));
            bssid.getStyleClass().add("ts-mono");
            bssid.setMinWidth(0);
            HBox box = new HBox(bssid);
            box.getStyleClass().add("ts-nearby-radio-cell");
            box.setAlignment(Pos.CENTER_LEFT);
            return box;
        }
        NearbyModel.NetworkRow line = (NearbyModel.NetworkRow) row;
        WifiNetwork network = line.entry().network();
        HBox box = new HBox(4);
        box.setAlignment(Pos.CENTER_LEFT);
        if (network.accessPoints().size() > 1) {
            Button toggle = Buttons.compact(Buttons.icon(line.expanded() ? Icon.CHEVRON_DOWN : Icon.CHEVRON_RIGHT,
                    (line.expanded() ? "Hide" : "Show") + " the access points of " + network.displayName()));
            toggle.getStyleClass().add("ts-nearby-expand");
            toggle.setOnAction(e -> toggleExpanded(network.id()));
            box.getChildren().add(toggle);
        } else {
            Region spacer = new Region();
            spacer.getStyleClass().add("ts-nearby-expand-space");
            box.getChildren().add(spacer);
        }
        Label name = new Label(network.displayName());
        name.setMinWidth(0);
        name.getStyleClass().add(network.connected() ? "ts-body-strong" : "ts-body");
        if (network.hidden()) {
            name.getStyleClass().add("ts-nearby-hidden");
        }
        box.getChildren().add(name);
        if (network.connected()) {
            box.getChildren().add(StateMark.label(StateMark.Kind.ON, "Connected"));
        }
        return box;
    }

    private static Node securityCell(NearbyModel.Row row) {
        var security = row instanceof NearbyModel.RadioRow radio ? radio.accessPoint().security()
                : row.entry().network().security();
        Chip chip = new Chip(NearbyWords.chipVariant(security), NearbyWords.chipMark(security), security.label());
        chip.getStyleClass().add("ts-chip-table");
        return chip;
    }

    private static Node signalCell(NearbyModel.Row row) {
        WifiAccessPoint ap = row instanceof NearbyModel.RadioRow radio ? radio.accessPoint()
                : row.entry().network().strongest();
        Region track = new Region();
        track.getStyleClass().add("ts-nearby-signal-track");
        Region fill = new Region();
        fill.getStyleClass().add("ts-nearby-signal-fill");
        fill.setMaxWidth(Region.USE_PREF_SIZE);
        fill.setPrefWidth(Math.max(2, 48 * ap.signalPercent() / 100.0));
        StackPane bar = new StackPane(track, fill);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setMinWidth(48);
        bar.setMaxWidth(48);
        Label value = new Label(NearbyWords.dbm(ap.signalDbm()));
        value.getStyleClass().add("ts-mono");
        value.setMinWidth(0);
        HBox box = new HBox(8, bar, value);
        box.setAlignment(Pos.CENTER_LEFT);
        Tips.install(box, ap.signalPercent() + " % · " + NearbyWords.signalWord(ap.signalDbm()));
        return box;
    }

    private String lastSeen(NearbyModel.Entry entry) {
        return entry.heardNow() ? "now" : Formats.ago(entry.lastSeen(), latestTime(), ui.clock().getZone());
    }

    private Instant latestTime() {
        return model.latest().map(WifiSurvey::takenAt).orElse(ui.clock().instant());
    }

    // Selection and detail ----------------------------------------------------------------------

    /** Selects a network by id in table, map and drawer; null clears. */
    /** For snapshots: the connected network's signal-activity pane. */
    SignalActivityPane signalPane() {
        return signalPane;
    }

    void select(String networkId) {
        if (disposed) {
            return;
        }
        String id = networkId != null && model.entry(networkId).isPresent() ? networkId : null;
        selectedId = id;
        syncing = true;
        try {
            selectRow(id);
            scene.select(id);
            if (id == null) {
                stopSignal();
                drawer.setOpen(false);
            } else {
                showDetail(id);
                drawer.setOpen(true);
            }
        } finally {
            syncing = false;
        }
    }

    private void sampleSignal() {
        if (!signalPane.watching()) {
            return;
        }
        var wireless = ui.app().wireless();
        work.run(wireless::connectedSignalDbm, dbm -> {
            if (signalPane.watching()) {
                dbm.ifPresent(value -> signalPane.sample(ui.clock().instant(), value));
            }
        }, problem -> { });
    }

    private void stopSignal() {
        if (signalPane.watching()) {
            signalPane.stop();
        }
        signalSampler.stop();
    }

    private void showDetail(String id) {
        Optional<NearbyModel.Entry> found = model.entry(id);
        if (found.isEmpty()) {
            return;
        }
        NearbyModel.Entry entry = found.get();
        WifiNetwork network = entry.network();
        drawer.setTitle(network.displayName());
        VBox content = new VBox(12);
        content.getStyleClass().add("ts-nearby-detail");
        Label state = network.connected() ? StateMark.label(StateMark.Kind.ON, "Connected — your network")
                : entry.heardNow() ? StateMark.label(StateMark.Kind.ON, "Heard now")
                : StateMark.label(StateMark.Kind.OFF, "Last heard " + lastSeen(entry));
        Chip chip = new Chip(NearbyWords.chipVariant(network.security()), NearbyWords.chipMark(network.security()),
                network.security().label());
        HBox head = new HBox(12, state, chip);
        head.setAlignment(Pos.CENTER_LEFT);
        content.getChildren().add(head);
        for (WifiFinding finding : WifiFinding.of(network)) {
            Banner banner = new Banner(Tone.WARNING, finding.title(), finding.detail() + " " + finding.advice());
            content.getChildren().add(banner);
        }
        WifiAccessPoint best = network.strongest();
        content.getChildren().addAll(
                field("Signal", NearbyWords.signalWord(best.signalDbm()) + " · " + best.signalPercent() + " % · "
                        + NearbyWords.dbm(best.signalDbm())),
                field("Band", NearbyWords.bands(network)),
                field("Channel", NearbyWords.channels(network)));
        if (network.connected()) {
            content.getChildren().add(signalPane);
        } else {
            stopSignal();
        }
        Label radiosTitle = new Label("ACCESS POINTS · " + network.accessPoints().size());
        radiosTitle.getStyleClass().add("ts-label");
        content.getChildren().add(radiosTitle);
        for (WifiAccessPoint ap : network.accessPoints()) {
            content.getChildren().add(radio(ap));
        }
        Label note = new Label("Heard by listening only. TerraScope has not connected to this network or sent "
                + "anything to it.");
        note.getStyleClass().add("ts-caption");
        note.setWrapText(true);
        note.setMinHeight(Region.USE_PREF_SIZE);
        content.getChildren().add(note);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("ts-nearby-detail-scroll");
        drawer.setContent(scroll);
    }

    private static Node field(String name, String value) {
        Label label = new Label(name.toUpperCase(java.util.Locale.ROOT));
        label.getStyleClass().add("ts-label");
        Label text = new Label(value);
        text.getStyleClass().add("ts-body");
        text.setWrapText(true);
        text.setMinHeight(Region.USE_PREF_SIZE);
        return new VBox(4, label, text);
    }

    private static Node radio(WifiAccessPoint ap) {
        Label bssid = new Label(Formats.mac(ap.bssid()));
        bssid.getStyleClass().add("ts-mono");
        Label vendor = new Label(ap.vendor().isEmpty() ? "Unknown maker" : ap.vendor());
        vendor.getStyleClass().add("ts-caption");
        HBox top = new HBox(8, bssid, vendor);
        top.setAlignment(Pos.CENTER_LEFT);
        if (ap.connected()) {
            top.getChildren().add(StateMark.label(StateMark.Kind.ON, "Connected"));
        }
        String line = NearbyWords.dbm(ap.signalDbm()) + " · " + ap.band().label() + " ch " + ap.channel() + " · "
                + NearbyWords.width(ap) + (ap.standardLabel().isEmpty() ? "" : " · " + ap.standardLabel());
        Label details = new Label(line);
        details.getStyleClass().add("ts-caption");
        details.setWrapText(true);
        details.setMinHeight(Region.USE_PREF_SIZE);
        VBox box = new VBox(2, top, details);
        String load = NearbyWords.load(ap);
        if (!load.isEmpty()) {
            Label loadLabel = new Label(load);
            loadLabel.getStyleClass().add("ts-caption");
            box.getChildren().add(loadLabel);
        }
        box.getStyleClass().add("ts-nearby-radio");
        return box;
    }

    // Channels and map --------------------------------------------------------------------------

    private void showChannels() {
        WifiBand band = bandControl.getValue();
        ChannelCongestion.Picture picture = ChannelCongestion.of(band, model.heardNow());
        chart.show(picture);
        recommendation.setText(ChannelCongestion.recommendation(picture));
    }

    private static Node mapKey() {
        HBox bands = new HBox(12);
        bands.setAlignment(Pos.CENTER_LEFT);
        Label closer = new Label("Closer = stronger");
        closer.setMinWidth(Region.USE_PREF_SIZE);
        bands.getChildren().add(closer);
        for (WifiBand band : WifiBand.values()) {
            Region mark = Glyph.DISC.mark();
            mark.getStyleClass().add(bandClass(band));
            Label label = new Label(band.label(), mark);
            label.setMinWidth(Region.USE_PREF_SIZE);
            bands.getChildren().add(label);
        }
        HBox shapes = new HBox(12, keyItem(Glyph.DISC, "WPA2 or better"), keyItem(Glyph.TRIANGLE, "WEP or WPA"),
                keyItem(Glyph.RING, "open"));
        shapes.setAlignment(Pos.CENTER_LEFT);
        VBox key = new VBox(2, bands, shapes);
        key.getStyleClass().add("ts-nearby-key");
        key.setMinWidth(0);
        return key;
    }

    private static Label keyItem(Glyph glyph, String word) {
        Region mark = glyph.mark();
        mark.getStyleClass().add("ts-nearby-key-shape");
        Label label = new Label(word, mark);
        label.setMinWidth(Region.USE_PREF_SIZE);
        return label;
    }

    static String bandClass(WifiBand band) {
        return switch (band) {
            case GHZ_2_4 -> "ts-nearby-band-24";
            case GHZ_5 -> "ts-nearby-band-5";
            case GHZ_6 -> "ts-nearby-band-6";
        };
    }

    private static String join(String first, String second) {
        if (first == null || first.isBlank()) {
            return second == null ? "" : second;
        }
        return second == null || second.isBlank() ? first : first + " " + second;
    }
}
