package com.terrascope.ui.capture;

import com.terrascope.fx3d.TrafficScene;
import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.capture.EndpointStat;
import com.terrascope.model.capture.FlowSample;
import com.terrascope.model.capture.IoBucket;
import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.model.capture.ProtocolNode;
import com.terrascope.service.CaptureAnalysis;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Legend;
import com.terrascope.ui.kit.SegmentedControl;
import com.terrascope.ui.kit.Tables;
import com.terrascope.ui.kit.UiWork;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeTableColumn;
import javafx.scene.control.TreeTableView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.time.Duration;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The statistics drawer of F4: live traffic (the {@link TrafficScene} during a live capture),
 * packets over time, top talkers and the family legend; the protocol hierarchy; conversations;
 * endpoints. Everything is computed off the JavaFX thread for the tab in sight, at most one
 * computation at a time; the screen asks for a refresh at most once per second.
 * Use on the JavaFX thread.
 */
final class StatisticsPanel {

    enum Tab {
        TRAFFIC("Traffic"), PROTOCOLS("Protocols"), CONVERSATIONS("Conversations"), ENDPOINTS("Endpoints");

        final String label;

        Tab(String label) {
            this.label = label;
        }
    }

    static final double SCENE_WIDTH = 328;
    static final double SCENE_HEIGHT = 240;
    static final int TALKERS = 5;
    static final int ROWS = 50;

    private record TrafficData(List<IoBucket> io, List<EndpointStat> talkers, Map<ProtocolFamily, Long> families,
                               long packets) {
    }

    private record ProtocolData(ProtocolNode root) {
    }

    private final UiWork.Scope work;
    private final Function<String, String> hostFilter;
    private final Consumer<String> onFilter;
    private final SegmentedControl<Tab> tabs = new SegmentedControl<>(List.of(Tab.values()), t -> t.label, Tab.TRAFFIC);
    private final Label scopeLine = new Label();
    private final StackPane body = new StackPane();
    private final VBox root;

    private final StackPane sceneHolder = new StackPane();
    private final Label sceneNote = new Label("Live traffic shows here while a capture runs on a connection.");
    private final IoGraph ioGraph = new IoGraph();
    private final TableView<EndpointStat> talkers = Tables.dense(new TableView<>());
    private final Button filterTalker = Buttons.compact(Buttons.withIcon(Buttons.secondary("Filter capture"), Icon.FILTER));
    private final Legend legend = new Legend("Protocol families");
    private final TreeTableView<ProtocolNode> protocols = new TreeTableView<>();
    private final TableView<ConversationStat> conversations = Tables.dense(new TableView<>());
    private final Label conversationDetail = new Label();
    private final TableView<EndpointStat> endpoints = Tables.dense(new TableView<>());
    private final Button filterEndpoint = Buttons.compact(Buttons.withIcon(Buttons.secondary("Filter capture"), Icon.FILTER));
    private final Map<Tab, Node> pages = new EnumMap<>(Tab.class);

    private TrafficScene scene;
    private boolean reducedMotion;
    private Collection<String> localAddresses = List.of();
    private CaptureAnalysis analysis;
    private String filter = "";
    private boolean live;
    private UiWork.Handle inFlight;
    private boolean dirty;
    private boolean loaded;
    private boolean wantPlaying;

    StatisticsPanel(UiWork.Scope work, Function<String, String> hostFilter, Consumer<String> onFilter) {
        this.work = work;
        this.hostFilter = hostFilter;
        this.onFilter = onFilter;
        scopeLine.getStyleClass().add("ts-caption");
        scopeLine.setWrapText(true);
        scopeLine.setMinHeight(Region.USE_PREF_SIZE);

        pages.put(Tab.TRAFFIC, trafficPage());
        pages.put(Tab.PROTOCOLS, protocolsPage());
        pages.put(Tab.CONVERSATIONS, conversationsPage());
        pages.put(Tab.ENDPOINTS, endpointsPage());
        body.getChildren().setAll(pages.get(Tab.TRAFFIC));
        VBox.setVgrow(body, Priority.ALWAYS);
        tabs.valueProperty().addListener((obs, was, now) -> {
            body.getChildren().setAll(pages.get(now));
            setScenePlaying(wantPlaying);
            refresh();
        });
        tabs.setMaxWidth(Region.USE_PREF_SIZE);
        root = new VBox(12, tabs, scopeLine, body);
        root.getStyleClass().add("ts-statistics");
        root.setFillWidth(true);
        showScope();
    }

    Node node() {
        return root;
    }

    Tab tab() {
        return tabs.getValue();
    }

    void setTab(Tab tab) {
        tabs.setValue(tab);
    }

    /** A new session (or none): forgets what was shown. */
    void setSession(CaptureAnalysis analysis, boolean live, Collection<String> localAddresses) {
        cancel();
        this.analysis = analysis;
        this.live = live;
        this.localAddresses = List.copyOf(localAddresses);
        loaded = false;
        talkers.getItems().clear();
        conversations.getItems().clear();
        endpoints.getItems().clear();
        protocols.setRoot(null);
        ioGraph.show(List.of());
        legend.clear();
        if (scene != null) {
            scene.reset();
            scene.setLocalAddresses(this.localAddresses);
        }
        showSceneOrNote();
    }

    /** The capture stopped: no more live traffic. */
    void setLive(boolean live) {
        this.live = live;
        showSceneOrNote();
        setScenePlaying(wantPlaying);
    }

    void setFilter(String displayFilter) {
        filter = displayFilter == null ? "" : displayFilter;
        showScope();
    }

    boolean loaded() {
        return loaded;
    }

    // Scene ---------------------------------------------------------------------------------------

    /** The scene exists once the drawer was first opened. */
    TrafficScene ensureScene() {
        if (scene == null) {
            scene = new TrafficScene();
            scene.setReducedMotion(reducedMotion);
            scene.setLocalAddresses(localAddresses);
            scene.setOnPeerSelected(address -> onFilter.accept(hostFilter.apply(address)));
            Node node = scene.node();
            node.setAccessibleText("Live traffic: this computer in the centre, the devices it talks to around it");
            sceneHolder.getChildren().setAll(node);
        }
        return scene;
    }

    boolean hasScene() {
        return scene != null;
    }

    void tick(List<FlowSample> flows) {
        if (scene != null) {
            scene.tick(flows);
        }
    }

    /** Plays the scene only while it can be seen and traffic flows. */
    void setScenePlaying(boolean playing) {
        wantPlaying = playing;
        if (scene == null) {
            return;
        }
        if (playing && live && tabs.getValue() == Tab.TRAFFIC) {
            scene.play();
        } else {
            scene.pause();
        }
    }

    void setReducedMotion(boolean reduced) {
        reducedMotion = reduced;
        if (scene != null) {
            scene.setReducedMotion(reduced);
        }
    }

    void dispose() {
        cancel();
        if (scene != null) {
            scene.dispose();
            scene = null;
        }
    }

    // Loading -------------------------------------------------------------------------------------

    /** Computes the tab in sight again; a request during a computation runs once it is done. */
    void refresh() {
        if (analysis == null) {
            return;
        }
        if (inFlight != null && !inFlight.done()) {
            dirty = true;
            return;
        }
        dirty = false;
        CaptureAnalysis source = analysis;
        String expression = filter;
        Tab tab = tabs.getValue();
        inFlight = switch (tab) {
            case TRAFFIC -> work.run(() -> new TrafficData(source.ioGraph(Duration.ofSeconds(1), expression),
                    source.endpoints(expression, TALKERS), families(source.summary().packetsByProtocol()),
                    source.summary().packets()), data -> done(source, () -> showTraffic(data)), this::failed);
            case PROTOCOLS -> work.run(() -> new ProtocolData(source.protocolHierarchy(expression)),
                    data -> done(source, () -> showProtocols(data.root())), this::failed);
            case CONVERSATIONS -> work.run(() -> source.conversations(expression, ROWS),
                    data -> done(source, () -> conversations.getItems().setAll(data)), this::failed);
            case ENDPOINTS -> work.run(() -> source.endpoints(expression, ROWS),
                    data -> done(source, () -> endpoints.getItems().setAll(data)), this::failed);
        };
    }

    private void failed(com.terrascope.ui.kit.Problem problem) {
        inFlight = null;
        scopeLine.setText(problem.message() + " " + problem.advice());
    }

    private void done(CaptureAnalysis source, Runnable show) {
        inFlight = null;
        if (source != analysis) {
            return;
        }
        show.run();
        loaded = true;
        if (dirty) {
            refresh();
        }
    }

    private void cancel() {
        if (inFlight != null) {
            inFlight.close();
            inFlight = null;
        }
        dirty = false;
    }

    static Map<ProtocolFamily, Long> families(Map<ProtocolKind, Long> byProtocol) {
        Map<ProtocolFamily, Long> families = new EnumMap<>(ProtocolFamily.class);
        byProtocol.forEach((kind, count) -> families.merge(kind.family(), count, Long::sum));
        return families;
    }

    private void showScope() {
        scopeLine.setText(filter.isBlank() ? "All packets of this capture."
                : "Packets matching " + filter + ".");
    }

    private void showSceneOrNote() {
        boolean show = live;
        sceneHolder.setVisible(show);
        sceneHolder.setManaged(show);
        sceneNote.setVisible(!show);
        sceneNote.setManaged(!show);
    }

    private void showTraffic(TrafficData data) {
        ioGraph.show(data.io());
        talkers.getItems().setAll(data.talkers());
        legend.clear();
        for (ProtocolFamily family : ProtocolFamily.values()) {
            long count = data.families().getOrDefault(family, 0L);
            legend.addFamily(family, data.packets() == 0 ? "0" + Formats.THIN + "%"
                    : Formats.percent((double) count / data.packets()));
        }
    }

    private void showProtocols(ProtocolNode rootNode) {
        TreeItem<ProtocolNode> item = treeOf(rootNode);
        item.setExpanded(true);
        protocols.setRoot(item);
    }

    private static TreeItem<ProtocolNode> treeOf(ProtocolNode node) {
        TreeItem<ProtocolNode> item = new TreeItem<>(node);
        item.setExpanded(true);
        for (ProtocolNode child : node.children()) {
            item.getChildren().add(treeOf(child));
        }
        return item;
    }

    // Pages ---------------------------------------------------------------------------------------

    private Node trafficPage() {
        sceneHolder.getStyleClass().add("ts-scene-holder");
        sceneHolder.setMinSize(0, SCENE_HEIGHT);
        sceneHolder.setPrefSize(SCENE_WIDTH, SCENE_HEIGHT);
        sceneHolder.setMaxSize(Double.MAX_VALUE, SCENE_HEIGHT);
        ioGraph.setMinWidth(0);
        sceneNote.getStyleClass().add("ts-caption");
        sceneNote.setWrapText(true);
        sceneNote.setMinHeight(Region.USE_PREF_SIZE);

        talkers.setAccessibleText("Top talkers");
        talkers.getColumns().setAll(List.of(
                Tables.mono("Address", EndpointStat::address, 18),
                Tables.numeric("Bytes", EndpointStat::bytes, Formats::bytes, 8)));
        for (var column : talkers.getColumns()) {
            column.setSortable(false);
        }
        fixHeight(talkers, TALKERS);
        Tables.placeholder(talkers, caption("No talkers yet."));
        wireHostFilter(talkers, filterTalker);

        VBox page = new VBox(8,
                label("Live traffic"), sceneHolder, sceneNote,
                label("Packets over time"), ioGraph,
                label("Top talkers"), talkers, filterTalker,
                legend);
        page.getStyleClass().add("ts-statistics-page");
        legend.setMaxWidth(Double.MAX_VALUE);
        return scroll(page);
    }

    private Node protocolsPage() {
        protocols.getStyleClass().addAll("ts-table-dense", "ts-protocols");
        protocols.setShowRoot(true);
        protocols.setFixedCellSize(26);
        protocols.setAccessibleText("Protocol hierarchy");
        // The names are what gets cut; the two numbers keep their width and the name takes the rest.
        protocols.setColumnResizePolicy(TreeTableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        TreeTableColumn<ProtocolNode, String> name = new TreeTableColumn<>("PROTOCOL");
        name.setCellValueFactory(f -> new ReadOnlyObjectWrapper<>(f.getValue().getValue().name()));
        name.setPrefWidth(150);
        TreeTableColumn<ProtocolNode, String> packets = new TreeTableColumn<>("PACKETS");
        packets.setCellValueFactory(f -> new ReadOnlyObjectWrapper<>(Formats.count(f.getValue().getValue().packets())));
        packets.getStyleClass().addAll("ts-mono", "ts-numeric");
        packets.setPrefWidth(Tables.columnWidth("Packets", 7));
        packets.setMinWidth(packets.getPrefWidth());
        packets.setMaxWidth(packets.getPrefWidth());
        TreeTableColumn<ProtocolNode, String> share = new TreeTableColumn<>("SHARE");
        share.setCellValueFactory(f -> {
            TreeItem<ProtocolNode> top = protocols.getRoot();
            long total = top == null ? 0 : top.getValue().packets();
            long count = f.getValue().getValue().packets();
            return new ReadOnlyObjectWrapper<>(total == 0 ? "" : Formats.percent((double) count / total));
        });
        share.getStyleClass().addAll("ts-mono", "ts-numeric");
        share.setPrefWidth(Tables.columnWidth("Share", 5));
        share.setMinWidth(share.getPrefWidth());
        share.setMaxWidth(share.getPrefWidth());
        for (TreeTableColumn<ProtocolNode, String> column : List.of(name, packets, share)) {
            column.setSortable(false);
            column.setReorderable(false);
        }
        protocols.getColumns().setAll(List.of(name, packets, share));
        protocols.setPlaceholder(caption("No packets yet."));
        VBox.setVgrow(protocols, Priority.ALWAYS);
        VBox page = new VBox(8, protocols);
        return page;
    }

    private Node conversationsPage() {
        conversations.setAccessibleText("Conversations");
        conversations.getColumns().setAll(List.of(
                Tables.mono("Conversation", CaptureText::conversation, 30),
                Tables.numeric("Bytes", ConversationStat::bytes, Formats::bytes, 8)));
        for (var column : conversations.getColumns()) {
            column.setSortable(false);
        }
        Tables.placeholder(conversations, caption("No conversations yet."));
        conversationDetail.getStyleClass().add("ts-caption");
        conversationDetail.setWrapText(true);
        conversationDetail.setMinHeight(Region.USE_PREF_SIZE);
        conversationDetail.setText("Select a conversation to see its packets in each direction.");
        conversations.getSelectionModel().selectedItemProperty().addListener((obs, was, now) ->
                conversationDetail.setText(now == null ? "Select a conversation to see its packets in each direction."
                        : CaptureText.conversation(now) + "\n" + CaptureText.conversationDetail(now)));
        VBox.setVgrow(conversations, Priority.ALWAYS);
        return new VBox(8, conversations, conversationDetail);
    }

    private Node endpointsPage() {
        endpoints.setAccessibleText("Endpoints");
        endpoints.getColumns().setAll(List.of(
                Tables.mono("Address", EndpointStat::address, 18),
                Tables.number("Packets", EndpointStat::packets, 7),
                Tables.numeric("Bytes", EndpointStat::bytes, Formats::bytes, 8)));
        for (var column : endpoints.getColumns()) {
            column.setSortable(false);
        }
        Tables.placeholder(endpoints, caption("No endpoints yet."));
        wireHostFilter(endpoints, filterEndpoint);
        VBox.setVgrow(endpoints, Priority.ALWAYS);
        return new VBox(8, endpoints, filterEndpoint);
    }

    private void wireHostFilter(TableView<EndpointStat> table, Button button) {
        button.setDisable(true);
        table.getSelectionModel().selectedItemProperty().addListener((obs, was, now) -> {
            button.setDisable(now == null);
            button.setAccessibleText(now == null ? "Filter capture" : "Filter capture on " + now.address());
        });
        Runnable filterSelected = () -> {
            EndpointStat selected = table.getSelectionModel().getSelectedItem();
            if (selected != null) {
                onFilter.accept(hostFilter.apply(selected.address()));
            }
        };
        button.setOnAction(e -> filterSelected.run());
        table.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2) {
                filterSelected.run();
            }
        });
        table.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                filterSelected.run();
                e.consume();
            }
        });
    }

    private static void fixHeight(TableView<?> table, int rows) {
        double height = 28 + rows * 26 + 6;
        table.setMinHeight(height);
        table.setPrefHeight(height);
        table.setMaxHeight(height);
    }

    private static Label label(String text) {
        Label label = new Label(text.toUpperCase(Locale.ROOT));
        label.getStyleClass().add("ts-label");
        return label;
    }

    private static Label caption(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("ts-caption");
        return label;
    }

    private static Node scroll(Node content) {
        ScrollPane pane = new ScrollPane(content);
        pane.setFitToWidth(true);
        pane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        pane.getStyleClass().add("ts-statistics-scroll");
        HBox.setHgrow(pane, Priority.ALWAYS);
        return pane;
    }
}
