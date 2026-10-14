package com.terrascope.ui.dashboard;

import com.terrascope.core.Events.RecordsChanged;
import com.terrascope.core.Events.SettingsChanged;
import com.terrascope.core.Fx;
import com.terrascope.core.Subscription;
import com.terrascope.fx3d.TopologyScene;
import com.terrascope.model.ids.IdsAlert;
import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.model.insights.InsightsSummary;
import com.terrascope.model.insights.NamedCount;
import com.terrascope.model.insights.Period;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.net.NetworkContext;
import com.terrascope.model.scan.Finding;
import com.terrascope.model.topology.TopologyGraph;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.Card;
import com.terrascope.ui.kit.Chip;
import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Glyph;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Icons;
import com.terrascope.ui.kit.Problem;
import com.terrascope.ui.kit.SegmentedControl;
import com.terrascope.ui.kit.StatStrip;
import com.terrascope.ui.kit.StatTile;
import com.terrascope.ui.kit.StateMark;
import com.terrascope.ui.kit.StatePane;
import com.terrascope.ui.kit.Tips;
import com.terrascope.ui.kit.UiWork;
import com.terrascope.ui.shell.NavRequest;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.RowConstraints;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.time.Clock;
import java.util.EnumSet;
import java.util.Set;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What this account has learned (DESIGN §F2): the period, the stat strip with deltas in words,
 * top protocols by family, findings, the network map card (a still {@link TopologyScene}), top
 * talkers, newly seen devices and recent activity. On first run the strip shows 0 and one
 * "Start here" card replaces the rest. Reloads when records change.
 */
public final class DashboardView implements View {

    static final double MAP_WIDTH = 336;
    static final double MAP_HEIGHT = 220;
    static final int ACTIVITY_LIMIT = 5;
    static final int LIST_LIMIT = 5;

    private static final String STYLESHEET = Objects.requireNonNull(
            DashboardView.class.getResource("dashboard.css"), "dashboard.css").toExternalForm();

    /** What one load of the cards brings back. */
    record Loaded(InsightsSummary summary, List<ActivityEntry> activity, boolean firstRun) {
    }

    /** What one load of the weather and the heatmap brings back. */
    record Extras(Weather.Forecast forecast, List<ActivityEntry> history) {
    }

    /** Which activity the heatmap shows. */
    enum HeatKind {
        ALL("All", EnumSet.of(ActivityKind.SCAN, ActivityKind.CAPTURE, ActivityKind.NEW_DEVICE, ActivityKind.WIFI,
                ActivityKind.WEB_REVIEW, ActivityKind.TERMINAL)),
        SCANS("Scans", EnumSet.of(ActivityKind.SCAN)),
        CAPTURES("Captures", EnumSet.of(ActivityKind.CAPTURE)),
        DEVICES("New devices", EnumSet.of(ActivityKind.NEW_DEVICE)),
        OTHER("Wi-Fi, web, terminal", EnumSet.of(ActivityKind.WIFI, ActivityKind.WEB_REVIEW, ActivityKind.TERMINAL));

        final String label;
        final Set<ActivityKind> kinds;

        HeatKind(String label, Set<ActivityKind> kinds) {
            this.label = label;
            this.kinds = kinds;
        }
    }

    /** Activity entries the heatmap reads: enough for twelve busy weeks. */
    static final int HISTORY_LIMIT = 20_000;

    /** What one load of the map card brings back. */
    record MapData(List<Device> devices, TopologyGraph graph) {
    }

    private final UiContext ui;
    private final Clock clock;
    private final UiWork.Scope work;
    private final List<Subscription> subscriptions = new ArrayList<>();
    private final ScrollPane root = new ScrollPane();

    private final SegmentedControl<Period> period;
    private final SegmentedControl<DashboardModel.Measure> measure;
    private final List<StatTile> tiles = new ArrayList<>();
    private final StatePane body = new StatePane();
    private final GridPane cards = new GridPane();
    private final Card startHere = new Card("Start here");
    private final Card protocols = new Card("Top protocols");
    private final Card findings = new Card("Findings");
    private final Card map = new Card("Network map");
    private final Card talkers = new Card("Top talkers");
    private final Card newDevices = new Card("Newly seen devices");
    private final Card activity = new Card("Recent activity");
    private final Card heat = new Card("Activity by hour · last 12 weeks");
    private final ActivityHeatmap heatmap;
    private final SegmentedControl<HeatKind> heatKind = new SegmentedControl<>(List.of(HeatKind.values()), k -> k.label,
            HeatKind.ALL);
    private final HBox weather = new HBox(14);
    private final Label weatherSky = new Label();
    private final Label weatherHeadline = new Label();
    private final Label weatherReasons = new Label();
    private final StackPane weatherIcon = new StackPane();
    private Extras extras;
    private UiWork.Handle extrasLoad;
    private final Label mapCaption = new Label();
    private String devicesCaption = "";
    private String wifiSuffix = "";
    private final TopologyScene scene;

    private Loaded loaded;
    private List<Device> knownDevices = List.of();
    private UiWork.Handle cardsLoad;
    private UiWork.Handle mapLoad;
    private boolean shown;
    private boolean stale = true;
    private boolean everLoaded;
    private boolean disposed;

    public DashboardView(UiContext ui) {
        this.ui = Objects.requireNonNull(ui);
        this.clock = ui.clock();
        this.work = new UiWork.Scope(ui.toasts());

        period = new SegmentedControl<>(List.of(Period.values()), DashboardModel::periodLabel, Period.LAST_30_DAYS);
        period.setAccessibleText("Period");
        period.valueProperty().addListener((obs, was, now) -> reloadCards());
        measure = new SegmentedControl<>(List.of(DashboardModel.Measure.values()), DashboardModel.Measure::label,
                DashboardModel.Measure.PACKETS);
        measure.setAccessibleText("Measure of the protocol chart");
        measure.getStyleClass().add("ts-compact");
        measure.valueProperty().addListener((obs, was, now) -> fillProtocols());

        buildWeather();
        Region headerSpace = new Region();
        HBox.setHgrow(headerSpace, Priority.ALWAYS);
        HBox header = new HBox(16, weather, headerSpace, period);
        header.setAlignment(Pos.CENTER_LEFT);
        header.setFillHeight(false);
        heatmap = new ActivityHeatmap(clock.getZone());
        heatKind.setAccessibleText("Activity shown in the heatmap");
        heatKind.getStyleClass().add("ts-compact");
        heatKind.valueProperty().addListener((obs, was, now) -> showHeatmap());
        heat.setActions(heatKind);
        Label heatLegend = heatLegend();
        heat.setContent(new VBox(8, heatmap, heatLegend));
        heat.getStyleClass().add("ts-dash-heat");

        for (String label : List.of("Scans run", "Devices found", "Open ports", "Packets")) {
            tiles.add(new StatTile(label, "0", ""));
        }
        StatStrip strip = new StatStrip(tiles.toArray(StatTile[]::new));

        scene = new TopologyScene();
        scene.setCompact(true);
        scene.setReducedMotion(ui.app().settings().current().reducedMotion());
        Node sceneNode = scene.node();
        sceneNode.setMouseTransparent(true);
        StackPane mapHost = new StackPane(sceneNode);
        mapHost.getStyleClass().add("ts-dash-map");
        mapHost.setMinSize(MAP_WIDTH, MAP_HEIGHT);
        mapHost.setPrefSize(MAP_WIDTH, MAP_HEIGHT);
        mapHost.setMaxSize(MAP_WIDTH, MAP_HEIGHT);
        mapCaption.getStyleClass().add("ts-caption");
        map.setContent(new VBox(8, mapHost, mapCaption));
        map.setOnOpen(() -> ui.navigator().show(ViewIds.TOPOLOGY));
        map.setAccessibleText("Network map. Opens Topology");
        Tips.install(map, "Open Topology");
        map.getStyleClass().add("ts-dash-map-card");
        map.setMinWidth(Region.USE_PREF_SIZE);
        map.setMaxWidth(Region.USE_PREF_SIZE);

        protocols.setActions(measure);

        layoutCards();

        EmptyState first = new EmptyState(Icon.CROSSHAIR, "Nothing recorded yet",
                "Run a scan or a capture and what TerraScope learns will collect here.");
        first.setPrimaryAction("Scan my network", () -> ui.navigator().show(ViewIds.SCANNER));
        startHere.setContent(first);
        startHere.getStyleClass().add("ts-dash-start");

        body.setContent(cards);
        body.setAlignment(Pos.TOP_LEFT);
        // Never squeeze the cards below their size: the dashboard scrolls instead.
        body.setMinHeight(Region.USE_PREF_SIZE);
        VBox.setVgrow(body, Priority.ALWAYS);

        VBox content = new VBox(16, header, strip, body);
        content.getStyleClass().add("ts-dashboard-content");
        content.setFillWidth(true);
        root.setContent(content);
        root.setFitToWidth(true);
        root.setFitToHeight(true);
        root.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        root.getStyleClass().add("ts-dashboard");
        root.getStylesheets().add(STYLESHEET);

        subscriptions.add(ui.app().events().subscribe(RecordsChanged.class, Fx.on(e -> recordsChanged())));
        subscriptions.add(ui.app().events().subscribe(SettingsChanged.class,
                Fx.on(e -> {
                    if (!disposed) {
                        scene.setReducedMotion(e.settings().reducedMotion());
                    }
                })));
    }

    @Override
    public String id() {
        return ViewIds.DASHBOARD;
    }

    @Override
    public String title() {
        return "Dashboard";
    }

    @Override
    public Node node() {
        return root;
    }

    @Override
    public void onShown() {
        shown = true;
        if (stale) {
            reload();
        }
    }

    @Override
    public void onHidden() {
        shown = false;
        // The map card never plays; nothing else runs while hidden.
    }

    @Override
    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        work.close();
        subscriptions.forEach(Subscription::close);
        subscriptions.clear();
        body.dispose();
        scene.dispose();
    }

    // Loading -----------------------------------------------------------------------------------

    private void recordsChanged() {
        if (disposed) {
            return;
        }
        stale = true;
        if (shown) {
            reload();
        }
    }

    private void reload() {
        stale = false;
        reloadCards();
        reloadMap();
        reloadExtras();
    }

    private void reloadExtras() {
        if (disposed) {
            return;
        }
        if (extrasLoad != null) {
            extrasLoad.close();
        }
        var insights = ui.app().insights();
        var ids = ui.app().ids();
        java.time.Instant now = clock.instant();
        extrasLoad = work.run(() -> {
            InsightsSummary week = insights.summary(Period.LAST_7_DAYS);
            List<IdsAlert> alerts = ids.current().map(s -> s.alerts()).orElse(List.of());
            Weather.Forecast forecast = Weather.of(week.recentFindings(), week.newDevices(), alerts, now);
            return new Extras(forecast, insights.recentActivity(HISTORY_LIMIT));
        }, this::showExtras, problem -> {
            weatherSky.setText("Unknown");
            weatherHeadline.setText("The weather could not be worked out");
            weatherReasons.setText(problem.message());
        });
    }

    void showExtras(Extras data) {
        if (disposed) {
            return;
        }
        extras = data;
        Weather.Forecast f = data.forecast();
        weatherSky.setText(f.sky().label);
        weatherHeadline.setText(f.headline());
        weatherReasons.setText(String.join(" · ", f.reasons()));
        Icon icon = switch (f.sky()) {
            case CALM -> Icon.SUN;
            case UNSETTLED -> Icon.CLOUD;
            case STORMY -> Icon.CLOUD_LIGHTNING;
        };
        weatherIcon.getChildren().setAll(Icons.of(icon, 28));
        weather.getStyleClass().removeAll("ts-dash-weather-calm", "ts-dash-weather-unsettled", "ts-dash-weather-stormy");
        weather.getStyleClass().add("ts-dash-weather-" + f.sky().name().toLowerCase(java.util.Locale.ROOT));
        weather.setAccessibleText("Network weather: " + f.sky().label + ". " + f.headline() + ". "
                + String.join(", ", f.reasons()));
        showHeatmap();
    }

    private void showHeatmap() {
        if (extras == null) {
            return;
        }
        Set<ActivityKind> kinds = heatKind.getValue().kinds;
        heatmap.show(extras.history(), e -> kinds.contains(e.kind()), clock.instant());
    }

    private void buildWeather() {
        weather.getStyleClass().add("ts-dash-weather");
        weather.setAlignment(Pos.CENTER_LEFT);
        weatherIcon.getStyleClass().add("ts-dash-weather-icon");
        weatherIcon.getChildren().setAll(Icons.of(Icon.SUN, 28));
        Label title = new Label("NETWORK WEATHER");
        title.getStyleClass().add("ts-label");
        weatherSky.getStyleClass().add("ts-dash-weather-sky");
        weatherHeadline.getStyleClass().add("ts-body-strong");
        weatherReasons.getStyleClass().add("ts-caption");
        weatherReasons.setWrapText(true);
        HBox line = new HBox(10, weatherSky, weatherHeadline);
        line.setAlignment(Pos.BASELINE_LEFT);
        VBox words = new VBox(2, title, line, weatherReasons);
        words.setMinWidth(0);
        weather.getChildren().setAll(weatherIcon, words);
        weather.setMinWidth(0);
        weather.setMaxWidth(760);
        weather.setAccessibleRole(javafx.scene.AccessibleRole.TEXT);
        weatherSky.setText("…");
        weatherHeadline.setText("Working out the weather");
    }

    private static Label heatLegend() {
        HBox swatches = new HBox(2);
        for (int i = 0; i < ActivityHeatmap.RAMP.size(); i++) {
            Region r = new Region();
            r.setMinSize(12, 12);
            r.setPrefSize(12, 12);
            r.setBackground(new javafx.scene.layout.Background(new javafx.scene.layout.BackgroundFill(
                    ActivityHeatmap.RAMP.get(i), new javafx.scene.layout.CornerRadii(2), javafx.geometry.Insets.EMPTY)));
            swatches.getChildren().add(r);
        }
        Label less = new Label("Less");
        less.getStyleClass().add("ts-caption");
        Label more = new Label("More · hover a square for what happened in that hour");
        more.getStyleClass().add("ts-caption");
        HBox legend = new HBox(6, less, swatches, more);
        legend.setAlignment(Pos.CENTER_LEFT);
        Label holder = new Label(null, legend);
        holder.setAccessibleText("Legend: lighter squares mean less activity, darker more");
        return holder;
    }

    private void reloadCards() {
        if (disposed) {
            return;
        }
        if (cardsLoad != null) {
            cardsLoad.close();
        }
        Period chosen = period.getValue();
        if (!everLoaded) {
            body.showLoading("Loading your dashboard");
        }
        var insights = ui.app().insights();
        cardsLoad = work.run(() -> {
            InsightsSummary summary = insights.summary(chosen);
            List<ActivityEntry> recent = insights.recentActivity(ACTIVITY_LIMIT);
            boolean firstRun = DashboardModel.nothingRecorded(summary.totals())
                    && (chosen == Period.ALL_TIME
                    || DashboardModel.nothingRecorded(insights.summary(Period.ALL_TIME).totals()));
            return new Loaded(summary, recent, firstRun);
        }, this::show, this::failed);
    }

    private void reloadMap() {
        if (disposed) {
            return;
        }
        if (mapLoad != null) {
            mapLoad.close();
        }
        if (knownDevices.isEmpty()) {
            map.showLoading("Loading the map");
        }
        var inventory = ui.app().inventory();
        var network = ui.app().network();
        mapLoad = work.run(() -> {
            List<Device> devices = inventory.devices("");
            NetworkContext context = devices.isEmpty() ? null : network.context();
            return new MapData(devices, DashboardModel.mapGraph(devices, context));
        }, this::showMap, problem -> map.showError(problem, this::reloadMap));
    }

    /** The cards could not be read: the strip must not keep numbers the error says are unknown. */
    void failed(Problem problem) {
        for (StatTile tile : tiles) {
            tile.setValue("–");
            tile.setDelta("Not available");
        }
        body.showError(problem, this::reloadCards);
    }

    // Rendering ---------------------------------------------------------------------------------

    void show(Loaded data) {
        everLoaded = true;
        loaded = data;
        InsightsSummary summary = data.summary();
        List<DashboardModel.Stat> stats = DashboardModel.stats(summary.totals(), summary.activity(), summary.period());
        for (int i = 0; i < tiles.size(); i++) {
            tiles.get(i).setValue(stats.get(i).value());
            tiles.get(i).setDelta(stats.get(i).delta());
        }
        wifiSuffix = DashboardModel.wifiSuffix(summary.totals());
        showMapCaption();
        if (data.firstRun()) {
            body.setContent(startHere);
            return;
        }
        body.setContent(cards);
        fillProtocols();
        fillFindings(summary.recentFindings());
        fillTalkers(summary.topTalkers());
        fillNewDevices(summary.newDevices());
        fillActivity(data.activity());
    }

    private void showMap(MapData data) {
        knownDevices = data.devices();
        scene.setGraph(data.graph());
        devicesCaption = DashboardModel.mapCaption(data.devices());
        showMapCaption();
        map.showContent();
        if (loaded != null && !loaded.firstRun()) {
            fillTalkers(loaded.summary().topTalkers());
        }
    }

    private void showMapCaption() {
        mapCaption.setText(devicesCaption + (devicesCaption.isEmpty() ? "" : wifiSuffix));
        map.setAccessibleText("Network map, " + mapCaption.getText() + ". Opens Topology");
    }

    private void fillProtocols() {
        if (loaded == null) {
            return;
        }
        DashboardModel.Measure chosen = measure.getValue();
        List<DashboardModel.Bar> bars = DashboardModel.protocolBars(loaded.summary().protocolMix(), chosen);
        if (bars.isEmpty()) {
            protocols.setContent(emptyLine("No captures in this period. Capture traffic to see which protocols your network uses."));
            return;
        }
        VBox rows = new VBox(6);
        for (DashboardModel.Bar bar : bars) {
            rows.getChildren().add(new BarRow(bar, DashboardModel.barValue(bar, chosen)));
        }
        protocols.setContent(rows);
    }

    private void fillFindings(List<Finding> list) {
        if (list.isEmpty()) {
            findings.setContent(emptyLine("No findings in this period."));
            return;
        }
        VBox rows = new VBox(0);
        for (Finding finding : list.stream().limit(LIST_LIMIT).toList()) {
            Chip chip = Chip.table(DashboardModel.chipOf(finding.severity()), finding.severity().label());
            String where = finding.port() == null ? finding.hostAddress()
                    : Formats.endpoint(finding.hostAddress(), finding.port());
            rows.getChildren().add(linkRow(chip, finding.title(), where, null,
                    () -> ui.navigator().show(ViewIds.HISTORY, new NavRequest.ShowDevice(finding.hostAddress())),
                    finding.severity().label() + ": " + finding.title() + " on " + where + ". " + finding.advice()));
        }
        findings.setContent(rows);
    }

    private void fillTalkers(List<NamedCount> list) {
        if (list.isEmpty()) {
            talkers.setContent(emptyLine("No captures in this period."));
            return;
        }
        Map<String, Device> byAddress = new HashMap<>();
        knownDevices.forEach(d -> byAddress.putIfAbsent(d.address(), d));
        VBox rows = new VBox(0);
        for (NamedCount talker : list.stream().limit(LIST_LIMIT).toList()) {
            Device device = byAddress.get(talker.name());
            String name = device == null || device.displayName().equals(talker.name()) ? null : device.displayName();
            Label address = mono(talker.name());
            Runnable open = device == null ? null
                    : () -> ui.navigator().show(ViewIds.HISTORY, new NavRequest.ShowDevice(talker.name()));
            rows.getChildren().add(linkRow(null, address, name, mono(Formats.bytes(talker.count())), open,
                    talker.name() + (name == null ? "" : ", " + name) + ", " + Formats.bytes(talker.count())));
        }
        talkers.setContent(rows);
    }

    private void fillNewDevices(List<Device> list) {
        if (list.isEmpty()) {
            newDevices.setContent(emptyLine("No new devices in this period."));
            return;
        }
        VBox rows = new VBox(0);
        for (Device device : list.stream().limit(LIST_LIMIT).toList()) {
            Label seen = new Label(Formats.ago(device.firstSeen(), clock.instant(), clock.getZone()));
            seen.getStyleClass().add("ts-caption");
            seen.setMinWidth(Region.USE_PREF_SIZE);
            rows.getChildren().add(linkRow(StateMark.of(StateMark.Kind.NEW), device.displayName(),
                    device.displayName().equals(device.address()) ? "New" : device.address(), seen,
                    () -> ui.navigator().show(ViewIds.HISTORY, new NavRequest.ShowDevice(device.address())),
                    "New device " + device.displayName() + ", " + device.address() + ", first seen " + seen.getText()));
        }
        newDevices.setContent(rows);
    }

    private void fillActivity(List<ActivityEntry> list) {
        if (list.isEmpty()) {
            activity.setContent(emptyLine("Nothing has happened yet."));
            return;
        }
        VBox rows = new VBox(0);
        for (ActivityEntry entry : list) {
            Label when = new Label(Formats.ago(entry.at(), clock.instant(), clock.getZone()));
            when.getStyleClass().add("ts-caption");
            when.setMinWidth(Region.USE_PREF_SIZE);
            String detail = DashboardModel.activityDetail(entry);
            Runnable open = DashboardModel.target(entry)
                    .<Runnable>map(request -> () -> ui.navigator().show(ViewIds.HISTORY, request))
                    .orElse(null);
            rows.getChildren().add(linkRow(null, entry.title(), detail, when, open,
                    entry.title() + ", " + detail + ", " + when.getText()));
        }
        activity.setContent(rows);
    }

    // Building blocks ---------------------------------------------------------------------------

    /**
     * Two rows on three columns: protocols, findings and the map card; below them talkers, new
     * devices and recent activity. The third column is as wide as the map card, so columns align.
     */
    private void layoutCards() {
        cards.setHgap(16);
        cards.setVgap(16);
        for (int i = 0; i < 2; i++) {
            ColumnConstraints grow = new ColumnConstraints();
            grow.setHgrow(Priority.ALWAYS);
            grow.setPercentWidth(-1);
            grow.setMinWidth(0);
            grow.setPrefWidth(0);
            grow.setFillWidth(true);
            cards.getColumnConstraints().add(grow);
        }
        ColumnConstraints fixed = new ColumnConstraints();
        fixed.setMinWidth(Region.USE_PREF_SIZE);
        fixed.setFillWidth(true);
        cards.getColumnConstraints().add(fixed);
        RowConstraints top = new RowConstraints();
        top.setVgrow(Priority.NEVER);
        RowConstraints bottom = new RowConstraints();
        bottom.setVgrow(Priority.ALWAYS);
        bottom.setFillHeight(true);
        cards.getRowConstraints().addAll(top, bottom);
        List<Card> all = List.of(protocols, findings, map, talkers, newDevices, activity);
        for (int i = 0; i < all.size(); i++) {
            Card card = all.get(i);
            card.getStyleClass().add(i < 3 ? "ts-dash-top" : "ts-dash-bottom");
            if (card != map) {
                card.setMinWidth(0);
                card.setMaxWidth(Double.MAX_VALUE);
            }
            card.setMaxHeight(Double.MAX_VALUE);
            cards.add(card, i % 3, i / 3);
        }
        RowConstraints third = new RowConstraints();
        third.setVgrow(Priority.NEVER);
        cards.getRowConstraints().add(third);
        heat.setMinWidth(0);
        heat.setMaxWidth(Double.MAX_VALUE);
        cards.add(heat, 0, 2, 3, 1);
        // The third column is as wide as the map card wants; long activity lines must not widen it
        // (they are cut with an ellipsis), else the map card and the card below it stop lining up.
        activity.setMaxWidth(Double.MAX_VALUE);
        activity.setMinWidth(0);
        activity.setPrefWidth(0);
        map.setMaxWidth(Double.MAX_VALUE);
    }

    private static Label emptyLine(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("ts-caption");
        label.setWrapText(true);
        label.setMinHeight(Region.USE_PREF_SIZE);
        return label;
    }

    private static Label mono(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("ts-mono");
        label.setMinWidth(Region.USE_PREF_SIZE);
        return label;
    }

    private static Node linkRow(Node lead, String title, String detail, Node trail, Runnable open, String accessible) {
        Label titleLabel = new Label(title);
        titleLabel.getStyleClass().add("ts-body");
        return linkRow(lead, titleLabel, detail, trail, open, accessible);
    }

    /**
     * A list row: optional leading mark, a title, a secondary line, an optional trailing value.
     * With {@code open} it is a button (keyboard and pointer), else plain text.
     */
    private static Node linkRow(Node lead, Label title, String detail, Node trail, Runnable open, String accessible) {
        title.setMinWidth(0);
        title.setTextOverrun(javafx.scene.control.OverrunStyle.ELLIPSIS);
        VBox words = new VBox(0, title);
        if (detail != null && !detail.isBlank()) {
            Label second = new Label(detail);
            second.getStyleClass().add("ts-caption");
            second.setMinWidth(0);
            words.getChildren().add(second);
        }
        words.setMinWidth(0);
        words.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(words, Priority.ALWAYS);
        HBox line = new HBox(8);
        line.setAlignment(Pos.CENTER_LEFT);
        if (lead != null) {
            line.getChildren().add(lead);
        }
        line.getChildren().add(words);
        if (trail != null) {
            line.getChildren().add(trail);
        }
        line.setMinWidth(0);
        if (open == null) {
            line.getStyleClass().add("ts-dash-item");
            line.setAccessibleText(accessible);
            return line;
        }
        Button button = new Button();
        button.getStyleClass().addAll("ts-dash-item", "ts-dash-link");
        button.setMnemonicParsing(false);
        button.setGraphic(line);
        button.setMaxWidth(Double.MAX_VALUE);
        button.setMinWidth(0);
        button.setAlignment(Pos.CENTER_LEFT);
        line.prefWidthProperty().bind(button.widthProperty().subtract(16));
        button.setAccessibleText(accessible);
        button.setOnAction(e -> open.run());
        return button;
    }

    /** One bar of the protocol chart: glyph and name, the bar in the family ink, percentage and value. */
    private static final class BarRow extends HBox {
        BarRow(DashboardModel.Bar bar, String value) {
            Label name = new Label(bar.family().label(), Glyph.family(bar.family()));
            name.getStyleClass().add("ts-body");
            name.setGraphicTextGap(8);
            name.setMinWidth(88);
            name.setPrefWidth(88);
            BarTrack track = new BarTrack(bar);
            HBox.setHgrow(track, Priority.ALWAYS);
            Label percent = mono(Formats.percent(bar.share()));
            percent.getStyleClass().add("ts-dash-num");
            percent.setMinWidth(44);
            percent.setAlignment(Pos.CENTER_RIGHT);
            Label amount = mono(value);
            amount.getStyleClass().addAll("ts-dash-num", "ts-secondary");
            amount.setMinWidth(56);
            amount.setAlignment(Pos.CENTER_RIGHT);
            getChildren().addAll(name, track, percent, amount);
            setSpacing(8);
            setAlignment(Pos.CENTER_LEFT);
            getStyleClass().add("ts-dash-bar-row");
            setAccessibleText(bar.family().label() + ", " + Formats.percent(bar.share()) + ", " + value);
        }
    }

    /** The bar itself: 12 thick, radius 2, length relative to the largest bar. */
    private static final class BarTrack extends Region {
        private final Region fill = new Region();
        private final double relative;

        BarTrack(DashboardModel.Bar bar) {
            this.relative = bar.relative();
            fill.getStyleClass().addAll("ts-dash-bar", Glyph.familyStyleClass(bar.family()));
            getChildren().add(fill);
            setMinWidth(40);
            setPrefHeight(20);
        }

        @Override
        protected void layoutChildren() {
            double width = Math.max(2, snapSizeX(getWidth() * relative));
            fill.resizeRelocate(0, snapPositionY((getHeight() - 12) / 2), width, 12);
        }
    }

    // For tests ---------------------------------------------------------------------------------

    StatePane body() {
        return body;
    }

    Node startHereCard() {
        return startHere;
    }

    Node cards() {
        return cards;
    }

    List<StatTile> tiles() {
        return List.copyOf(tiles);
    }

    SegmentedControl<Period> period() {
        return period;
    }

    Loaded loaded() {
        return loaded;
    }

    Card mapCard() {
        return map;
    }

    /** Scrolls to the bottom (the heatmap); for snapshots. */
    void scrollToBottom() {
        root.setVvalue(1);
    }

    ActivityHeatmap heatmap() {
        return heatmap;
    }

    String weatherText() {
        return weatherSky.getText() + " · " + weatherHeadline.getText() + " · " + weatherReasons.getText();
    }

    void heatKind(HeatKind kind) {
        heatKind.setValue(kind);
    }

    Card activityCard() {
        return activity;
    }

    boolean everLoaded() {
        return everLoaded;
    }
}
