package com.terrascope.ui.topology;

import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.RecordsChanged;
import com.terrascope.core.Events.SettingsChanged;
import com.terrascope.core.Events.TrafficTick;
import com.terrascope.core.Fx;
import com.terrascope.core.Subscription;
import com.terrascope.fx3d.TopologyScene;
import com.terrascope.fx3d.TopologyScene.LabelMode;
import com.terrascope.model.capture.FlowSample;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.net.NetworkContext;
import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.model.topology.NodeStatus;
import com.terrascope.ui.history.Blocks;
import com.terrascope.ui.history.DeviceActions;
import com.terrascope.ui.history.DeviceStatus;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.Chip;
import com.terrascope.ui.kit.Drawer;
import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Glyph;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Icons;
import com.terrascope.ui.kit.Legend;
import com.terrascope.ui.kit.SegmentedControl;
import com.terrascope.ui.kit.StateMark;
import com.terrascope.ui.kit.StatePane;
import com.terrascope.ui.kit.Toolbars;
import com.terrascope.ui.kit.UiWork;
import com.terrascope.ui.shell.Command;
import com.terrascope.ui.shell.CommandTarget;
import com.terrascope.ui.shell.NavRequest;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * The map of known devices (DESIGN §F5): device list (280, toggled) on the left, the 3D map in
 * the middle, the detail panel (340, on selection) on the right; list and map select together.
 * Where there is no room for both side panels (1100 px windows) only one is open at a time.
 * The map is rebuilt when the inventory changes and shows the traffic of a running capture.
 */
public final class TopologyView implements View, CommandTarget {

    static final double LIST_WIDTH = 280;
    static final double DETAIL_WIDTH = 340;
    static final double MAP_MIN_WIDTH = 480;
    /** At most this many pulses per traffic tick (10 ticks per second, scene budget 200). */
    static final int MAX_PULSES_PER_TICK = 16;

    private final UiContext ui;
    private final UiWork.Scope work;
    private final List<Subscription> subscriptions = new ArrayList<>();
    private final TopologyScene scene = new TopologyScene();
    private final BorderPane root = new BorderPane();
    private final StatePane body = new StatePane();
    private final HBox main = new HBox();
    private final HBox toolbar;
    private final Drawer listDrawer;
    private final Drawer detailDrawer;
    private final ObservableList<Device> devices = FXCollections.observableArrayList();
    private final FilteredList<Device> shownDevices = new FilteredList<>(devices, d -> true);
    private final ListView<Device> list = new ListView<>(shownDevices);
    private final Label listCount = new Label();
    private final ToggleButton devicesToggle = new ToggleButton("Devices");
    private final TextField filter = new TextField();
    private final SegmentedControl<LabelMode> labels;
    private final Label summary = new Label();
    private final Label noMatch = new Label();

    private MapModel model = MapModel.empty();
    private volatile NetworkContext context;
    private String selectedId;
    private String pendingAddress;
    private UiWork.Handle loading;
    private boolean syncing;
    private boolean shown;
    private boolean loadedOnce;
    private boolean stale = true;
    private boolean disposed;

    public TopologyView(UiContext ui) {
        this.ui = Objects.requireNonNull(ui);
        this.work = new UiWork.Scope(ui.toasts());

        devicesToggle.getStyleClass().add("ts-btn-ghost");
        devicesToggle.setGraphic(Icons.of(Icon.SIDEBAR));
        devicesToggle.setMnemonicParsing(false);
        devicesToggle.setMinWidth(Region.USE_PREF_SIZE);
        devicesToggle.setAccessibleText("Device list");
        filter.setPromptText("Filter devices");
        filter.setAccessibleText("Filter devices by name, address or MAC");
        filter.setPrefColumnCount(16);
        filter.setMinWidth(120);
        Label labelsCaption = new Label("Labels");
        labelsCaption.getStyleClass().add("ts-caption");
        labelsCaption.setMinWidth(Region.USE_PREF_SIZE);
        labels = new SegmentedControl<>(List.of(LabelMode.KEY, LabelMode.ALL),
                mode -> mode == LabelMode.KEY ? "Key" : "All", LabelMode.KEY);
        labels.setAccessibleText("Labels on the map");
        labels.valueProperty().addListener((o, was, now) -> scene.setLabelMode(now));
        Button zoomOut = Buttons.icon(Icon.ZOOM_OUT, "Zoom out");
        zoomOut.setOnAction(e -> scene.zoomOut());
        Button zoomIn = Buttons.icon(Icon.ZOOM_IN, "Zoom in");
        zoomIn.setOnAction(e -> scene.zoomIn());
        Button reset = Buttons.withIcon(Buttons.ghost("Reset view"), Icon.ROTATE_CCW);
        reset.setOnAction(e -> scene.resetView());
        summary.getStyleClass().add("ts-caption");
        summary.setMinWidth(0);
        toolbar = Toolbars.ruledBar(devicesToggle, filter, Toolbars.separator(), labelsCaption, labels,
                Toolbars.separator(), zoomOut, zoomIn, reset, Toolbars.spacer(), summary);

        Node listContent = buildList();
        listDrawer = new Drawer(Side.LEFT, LIST_WIDTH, null, listContent);
        listContent.getStyleClass().remove("ts-drawer-body");
        detailDrawer = new Drawer(Side.RIGHT, DETAIL_WIDTH, "", null);
        devicesToggle.selectedProperty().bindBidirectional(listDrawer.openProperty());
        listDrawer.setOpen(true);
        listDrawer.openProperty().addListener((o, was, open) -> {
            if (open && !roomForBoth() && detailDrawer.isOpen()) {
                detailDrawer.setOpen(false);
            }
        });
        detailDrawer.openProperty().addListener((o, was, open) -> {
            if (open && !roomForBoth() && listDrawer.isOpen()) {
                listDrawer.setOpen(false);
            }
            if (!open && selectedId != null && !syncing) {
                clearSelection();
            }
        });
        main.widthProperty().addListener((o, was, now) -> {
            if (!roomForBoth() && listDrawer.isOpen() && detailDrawer.isOpen()) {
                listDrawer.setOpen(false);
            }
        });

        Node map = scene.node();
        if (map instanceof Region region) {
            region.setMinSize(0, 0);
            region.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
        }
        Legend legend = legend();
        StackPane.setAlignment(legend, Pos.BOTTOM_LEFT);
        StackPane.setMargin(legend, new Insets(16));
        StackPane mapPane = new StackPane(map, legend);
        mapPane.getStyleClass().add("ts-topology-map");
        mapPane.setMinWidth(0);
        HBox.setHgrow(mapPane, Priority.ALWAYS);
        main.getChildren().addAll(listDrawer, mapPane, detailDrawer);
        main.setMinSize(0, 0);
        body.setContent(main);

        root.setTop(toolbar);
        root.setCenter(body);
        root.getStyleClass().add("ts-topology");
        root.getStylesheets().add(Objects.requireNonNull(TopologyView.class.getResource("topology.css")).toExternalForm());
        root.setMinSize(0, 0);

        filter.textProperty().addListener((o, was, now) -> applyFilter(now));
        list.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> {
            if (!syncing && now != null) {
                select(model.idOf(now), true);
            }
        });
        scene.setOnNodeSelected(id -> {
            if (id == null) {
                clearSelection();
            } else {
                selectFromMap(id);
            }
        });
        scene.setOnNodeActivated(id -> model.device(id).ifPresent(d ->
                ui.navigator().show(ViewIds.HISTORY, new NavRequest.ShowDevice(d.address()))));
        scene.setReducedMotion(ui.app().settings().current().reducedMotion());

        subscriptions.add(ui.app().events().subscribe(RecordsChanged.class, Fx.on(changed -> {
            if (changed.kind() == RecordKind.DEVICES || changed.kind() == RecordKind.ALL) {
                stale = true;
                if (shown) {
                    load(false);
                }
            }
        })));
        subscriptions.add(ui.app().events().subscribe(SettingsChanged.class,
                Fx.on(changed -> scene.setReducedMotion(changed.settings().reducedMotion()))));
        subscriptions.add(ui.app().events().subscribe(TrafficTick.class, Fx.on(this::pulses)));
    }

    @Override
    public String id() {
        return ViewIds.TOPOLOGY;
    }

    @Override
    public String title() {
        return "Topology";
    }

    @Override
    public Node node() {
        return root;
    }

    @Override
    public void onShown() {
        shown = true;
        scene.play();
        if (stale || !loadedOnce) {
            load(!loadedOnce);
        }
    }

    @Override
    public void onHidden() {
        shown = false;
        scene.pause();
    }

    @Override
    public void accept(NavRequest request) {
        if (request instanceof NavRequest.ShowDevice show) {
            if (loadedOnce && (loading == null || loading.done())) {
                showAddress(show.address());
            } else {
                pendingAddress = show.address();
            }
        }
    }

    @Override
    public boolean handle(Command command) {
        switch (command) {
            case TOGGLE_PANEL -> {
                listDrawer.toggle();
                return true;
            }
            case CLOSE -> {
                if (detailDrawer.isOpen() || selectedId != null) {
                    clearSelection();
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
        if (disposed) {
            return;
        }
        disposed = true;
        shown = false;
        work.close();
        subscriptions.forEach(Subscription::close);
        subscriptions.clear();
        scene.dispose();
    }

    // Loading -----------------------------------------------------------------------------------

    private void load(boolean showLoading) {
        if (disposed) {
            return;
        }
        if (loading != null) {
            loading.close();
        }
        stale = false;
        if (showLoading) {
            toolbar.setDisable(true);
            body.showLoading("Loading your map");
        }
        loading = work.run(() -> {
            NetworkContext known = context;
            if (known == null) {
                known = ui.app().network().context();
                context = known;
            }
            return MapModel.build(ui.app().inventory().devices(""), known);
        }, this::apply, problem -> {
            if (!loadedOnce) {
                toolbar.setDisable(true);
                body.showError(problem, () -> load(true));
            } else {
                UiWork.toast(ui.toasts(), problem);
            }
        });
    }

    private void apply(MapModel built) {
        loadedOnce = true;
        model = built;
        toolbar.setDisable(false);
        if (built.devices().isEmpty()) {
            toolbar.setVisible(false);
            toolbar.setManaged(false);
            body.showEmpty(emptyState());
            scene.setGraph(built.graph());
            devices.clear();
            selectedId = null;
            detailDrawer.setOpen(false);
            pendingAddress = null;
            return;
        }
        toolbar.setVisible(true);
        toolbar.setManaged(true);
        body.showContent();
        scene.setGraph(built.graph());
        syncing = true;
        try {
            devices.setAll(built.devices());
        } finally {
            syncing = false;
        }
        summary.setText(DeviceStatus.summary(built.devices()));
        listCount.setText(Formats.count(built.devices().size()));
        applyFilter(filter.getText());
        if (pendingAddress != null) {
            String address = pendingAddress;
            pendingAddress = null;
            showAddress(address);
        } else if (selectedId != null) {
            if (stillThere(selectedId)) {
                select(selectedId, false);
            } else {
                clearSelection();
            }
        }
    }

    private boolean stillThere(String id) {
        if (MapModel.isGroup(id)) {
            return !model.groupDevices(MapModel.groupName(id)).isEmpty();
        }
        return model.device(id).isPresent() || id.equals(MapModel.YOU) && model.youAddress() != null
                || id.equals(MapModel.GATEWAY) && model.gatewayAddress() != null;
    }

    // Selection ---------------------------------------------------------------------------------

    private void showAddress(String address) {
        String id = model.idOf(address);
        if (id == null) {
            ui.toasts().info(address + " is not on your map yet.");
            return;
        }
        select(id, true);
    }

    /** Selects a node from the list or a request: map, list and detail follow. */
    private void select(String id, boolean focus) {
        if (id == null) {
            clearSelection();
            return;
        }
        if (focus) {
            scene.focusOn(id);
        } else {
            scene.select(id);
        }
        selectFromMap(id);
    }

    /** The map selected a node (or was told to): list and detail follow. */
    private void selectFromMap(String id) {
        selectedId = id;
        syncing = true;
        try {
            Optional<Device> device = model.device(id);
            if (device.isPresent()) {
                long wanted = device.get().id();
                Device row = shownDevices.stream().filter(d -> d.id() == wanted).findFirst().orElse(null);
                if (row != null) {
                    list.getSelectionModel().select(row);
                    list.scrollTo(row);
                } else {
                    list.getSelectionModel().clearSelection();
                }
            } else {
                list.getSelectionModel().clearSelection();
            }
            showDetail(id);
        } finally {
            syncing = false;
        }
    }

    private void clearSelection() {
        selectedId = null;
        syncing = true;
        try {
            scene.select(null);
            list.getSelectionModel().clearSelection();
            detailDrawer.setOpen(false);
        } finally {
            syncing = false;
        }
    }

    private boolean roomForBoth() {
        double width = main.getWidth();
        return width <= 0 || width >= LIST_WIDTH + DETAIL_WIDTH + MAP_MIN_WIDTH;
    }

    private void applyFilter(String text) {
        String wanted = text == null ? "" : text.strip().toLowerCase(Locale.ROOT);
        Device keep = list.getSelectionModel().getSelectedItem();
        syncing = true;
        try {
            shownDevices.setPredicate(device -> wanted.isEmpty() || matches(device, wanted));
            if (keep != null && shownDevices.contains(keep)) {
                list.getSelectionModel().select(keep);
            }
        } finally {
            syncing = false;
        }
        if (!wanted.isEmpty() && !listDrawer.isOpen()) {
            listDrawer.setOpen(true);
        }
        noMatch.setText("Nothing matches “" + (text == null ? "" : text.strip())
                + "”. Check the spelling, or search by address or MAC.");
        listCount.setText(wanted.isEmpty() ? Formats.count(devices.size())
                : Formats.count(shownDevices.size()) + " of " + Formats.count(devices.size()));
    }

    static boolean matches(Device device, String wanted) {
        for (String value : new String[] {device.displayName(), device.address(), device.mac(), device.vendor(),
                device.hostname(), device.label()}) {
            if (value != null && value.toLowerCase(Locale.ROOT).contains(wanted)) {
                return true;
            }
        }
        return false;
    }

    // Traffic -----------------------------------------------------------------------------------

    private void pulses(TrafficTick tick) {
        if (!shown || disposed || !loadedOnce) {
            return;
        }
        for (String[] pulse : pulsesOf(tick.flows(), model)) {
            scene.pulse(pulse[0], pulse[1], com.terrascope.model.capture.ProtocolFamily.valueOf(pulse[2]));
        }
    }

    /** From, to and family name of the pulses a tick shows: known addresses only, busiest first. */
    static List<String[]> pulsesOf(List<FlowSample> flows, MapModel model) {
        List<String[]> out = new ArrayList<>();
        flows.stream().sorted(Comparator.comparingLong(FlowSample::bytes).reversed()).forEach(flow -> {
            if (out.size() >= MAX_PULSES_PER_TICK) {
                return;
            }
            String from = model.idOf(flow.source());
            String to = model.idOf(flow.destination());
            if (from != null && to != null && !from.equals(to)) {
                out.add(new String[] {from, to, flow.family().name()});
            }
        });
        return out;
    }

    // Building ----------------------------------------------------------------------------------

    private Node buildList() {
        Label heading = new Label("DEVICES");
        heading.getStyleClass().add("ts-label");
        listCount.getStyleClass().add("ts-label");
        HBox header = new HBox(6, heading, listCount);
        header.getStyleClass().add("ts-topology-list-header");
        header.setAlignment(Pos.CENTER_LEFT);
        list.getStyleClass().add("ts-two-line");
        list.setFixedCellSize(44);
        list.setAccessibleText("Devices on the map");
        list.setCellFactory(view -> new DeviceCell());
        noMatch.getStyleClass().add("ts-caption");
        noMatch.setWrapText(true);
        noMatch.setPadding(new Insets(16));
        noMatch.setAlignment(Pos.TOP_LEFT);
        list.setPlaceholder(noMatch);
        VBox.setVgrow(list, Priority.ALWAYS);
        VBox box = new VBox(header, list);
        box.getStyleClass().add("ts-topology-list");
        return box;
    }

    private Legend legend() {
        Legend legend = new Legend("Legend");
        Region gateway = Glyph.DISC.node();
        gateway.getStyleClass().add("ts-topology-gateway-mark");
        Region you = Glyph.SQUARE.node();
        you.getStyleClass().add("ts-tone-info");
        Region group = Glyph.DISC.mark();
        group.getStyleClass().add("ts-topology-gateway-mark");
        legend.add(gateway, "Gateway", null)
                .add(you, "You, this computer", null)
                .add(group, "Group of devices", null)
                .add(StateMark.of(StateMark.Kind.ON), "Online", null)
                .add(StateMark.of(StateMark.Kind.NEW), "New", null)
                .add(StateMark.of(StateMark.Kind.OFF), "Offline or unknown", null);
        legend.setAccessibleText("Legend: gateway, you, group of devices, online, new, offline or unknown");
        return legend;
    }

    private EmptyState emptyState() {
        EmptyState empty = new EmptyState(Icon.SHARE_2, "Your map is empty",
                "Devices appear here as scans and captures find them.");
        empty.setPrimaryAction("Scan my network", this::scanMyNetwork);
        return empty;
    }

    private void scanMyNetwork() {
        NetworkContext known = context;
        String target = known == null ? null : known.suggestedTarget();
        if (target == null || target.isBlank()) {
            ui.navigator().show(ViewIds.SCANNER);
        } else {
            ui.navigator().show(ViewIds.SCANNER, new NavRequest.ScanTargets(target));
        }
    }

    // Detail ------------------------------------------------------------------------------------

    private void showDetail(String id) {
        VBox content = new VBox(16);
        content.getStyleClass().add("ts-topology-detail");
        Optional<Device> device = model.device(id);
        if (device.isPresent()) {
            detailDrawer.setTitle(MapModel.YOU.equals(id) ? "This computer" : device.get().displayName());
            fillDevice(content, device.get(), MapModel.YOU.equals(id));
        } else if (MapModel.isGroup(id)) {
            String group = MapModel.groupName(id);
            detailDrawer.setTitle(group.isBlank() || group.equals("Other") ? "Other devices" : group);
            fillGroup(content, group);
        } else if (MapModel.GATEWAY.equals(id)) {
            detailDrawer.setTitle("Gateway");
            fillGateway(content);
        } else if (MapModel.YOU.equals(id)) {
            detailDrawer.setTitle("This computer");
            fillYou(content);
        } else {
            detailDrawer.setOpen(false);
            return;
        }
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("ts-topology-detail-scroll");
        detailDrawer.setContent(scroll);
        scroll.getStyleClass().remove("ts-drawer-body");
        detailDrawer.setOpen(true);
    }

    private void fillDevice(VBox content, Device device, boolean thisComputer) {
        NodeStatus status = DeviceStatus.of(device);
        HBox state = new HBox(8, StateMark.label(DeviceStatus.mark(status), DeviceStatus.word(status)));
        state.setAlignment(Pos.CENTER_LEFT);
        if (device.gateway()) {
            state.getChildren().add(new Chip(Chip.Variant.NEUTRAL, "Gateway"));
        }
        if (thisComputer) {
            state.getChildren().add(new Chip(Chip.Variant.INFO, "You"));
        }
        Label address = new Label(device.address());
        address.getStyleClass().add("ts-mono-lg");
        VBox identity = new VBox(4, address);
        if (thisComputer || !device.displayName().equals(device.address())) {
            identity.getChildren().add(Blocks.sentence(thisComputer ? device.displayName() : nameLine(device), true));
        }
        content.getChildren().addAll(state, identity,
                Blocks.pair(Blocks.field("MAC", device.mac() == null ? null : Formats.mac(device.mac()), true),
                        Blocks.field("Vendor", device.vendor(), false)));
        if (device.osFamily() != null && !device.osFamily().isBlank()) {
            content.getChildren().add(Blocks.field("System", device.osFamily(), false));
        }

        VBox ports = Blocks.section("Open ports " + device.openPorts().size());
        if (device.openPorts().isEmpty()) {
            ports.getChildren().add(Blocks.sentence("No open ports were found in the latest scan.", true));
        } else {
            for (Integer port : device.openPorts()) {
                Label number = new Label(port + "/tcp");
                number.getStyleClass().add("ts-mono");
                number.setMinWidth(72);
                Label name = new Label(ui.app().network().serviceName(port, TransportProtocol.TCP).orElse(""));
                name.getStyleClass().addAll("ts-mono", "ts-secondary");
                name.setMinWidth(0);
                HBox line = new HBox(8, StateMark.of(StateMark.Kind.ON), number, name);
                line.setAlignment(Pos.CENTER_LEFT);
                ports.getChildren().add(line);
            }
        }
        content.getChildren().add(ports);

        content.getChildren().add(Blocks.pair(
                Blocks.field("First seen", when(device.firstSeen()), false),
                Blocks.field("Last seen", when(device.lastSeen()), false)));
        content.getChildren().add(Blocks.field("Seen in", Formats.plural(device.timesSeen(), "scan", "scans"), false));
        if (!device.notes().isBlank()) {
            content.getChildren().add(Blocks.section("Notes", Blocks.sentence(device.notes(), false)));
        }

        Button scan = Buttons.withIcon(Buttons.secondary("Scan this device"), Icon.CROSSHAIR);
        scan.setOnAction(e -> ui.navigator().show(ViewIds.SCANNER, new NavRequest.ScanTargets(device.address())));
        Button terminal = Buttons.withIcon(Buttons.secondary("Open in Terminal"), Icon.TERMINAL);
        terminal.setOnAction(e -> openTerminal(device.address()));
        Button capture = Buttons.withIcon(Buttons.secondary("Filter capture"), Icon.FILTER);
        capture.setOnAction(e -> ui.navigator().show(ViewIds.CAPTURE, new NavRequest.CaptureHost(device.address())));
        Button history = Buttons.withIcon(Buttons.secondary("Show in History"), Icon.CLOCK);
        history.setOnAction(e -> ui.navigator().show(ViewIds.HISTORY, new NavRequest.ShowDevice(device.address())));
        Button rename = Buttons.withIcon(Buttons.secondary("Rename"), Icon.EDIT_2);
        rename.setOnAction(e -> DeviceActions.rename(ui, work, device, null));
        List<Button> buttons = new ArrayList<>(List.of(scan, terminal, capture, history));
        if (device.recent()) {
            Button known = Buttons.withIcon(Buttons.secondary("Mark as known"), Icon.CHECK);
            known.setOnAction(e -> DeviceActions.markKnown(ui, work, device, null));
            buttons.add(known);
        }
        buttons.add(rename);
        content.getChildren().add(Blocks.buttons(buttons.toArray(Button[]::new)));
    }

    private static String nameLine(Device device) {
        if (device.hostname() != null && !device.hostname().isBlank() && !device.hostname().equals(device.displayName())) {
            return device.displayName() + " · " + device.hostname();
        }
        return device.displayName();
    }

    private void fillGroup(VBox content, String group) {
        List<Device> members = model.groupDevices(group);
        content.getChildren().add(Blocks.sentence(DeviceStatus.summary(members) + ".", false));
        content.getChildren().add(Blocks.sentence(group.isBlank()
                ? "The map groups devices to stay readable. The device list shows every device."
                : "Devices whose addresses are in " + group + ". The device list shows every device.", true));
        VBox rows = Blocks.section("Devices " + members.size());
        int shownRows = 0;
        for (Device member : members) {
            if (shownRows++ >= 60) {
                rows.getChildren().add(Blocks.sentence("and " + (members.size() - 60) + " more in the device list.", true));
                break;
            }
            Hyperlink link = new Hyperlink(member.displayName());
            link.setOnAction(e -> select(model.idOf(member), true));
            link.setMinWidth(0);
            HBox line = Blocks.line(StateMark.of(DeviceStatus.mark(member)), member.address());
            line.getChildren().add(1, link);
            HBox.setHgrow(link, Priority.SOMETIMES);
            rows.getChildren().add(line);
        }
        content.getChildren().add(rows);
        if (group.contains("/") && !group.contains(":")) {
            Button scan = Buttons.withIcon(Buttons.secondary("Scan " + group), Icon.CROSSHAIR);
            scan.setOnAction(e -> ui.navigator().show(ViewIds.SCANNER, new NavRequest.ScanTargets(group)));
            content.getChildren().add(Blocks.buttons(scan));
        }
    }

    private void fillGateway(VBox content) {
        String address = model.gatewayAddress();
        Label mono = new Label(address);
        mono.getStyleClass().add("ts-mono-lg");
        content.getChildren().addAll(StateMark.label(StateMark.Kind.OFF, "Unknown"), mono,
                Blocks.sentence("This computer sends traffic for other networks through this gateway. It is not among "
                        + "your devices yet: scan it to learn more about it.", true));
        Button scan = Buttons.withIcon(Buttons.secondary("Scan this device"), Icon.CROSSHAIR);
        scan.setOnAction(e -> ui.navigator().show(ViewIds.SCANNER, new NavRequest.ScanTargets(address)));
        Button terminal = Buttons.withIcon(Buttons.secondary("Open in Terminal"), Icon.TERMINAL);
        terminal.setOnAction(e -> openTerminal(address));
        content.getChildren().add(Blocks.buttons(scan, terminal));
    }

    private void fillYou(VBox content) {
        Label mono = new Label(model.youAddress());
        mono.getStyleClass().add("ts-mono-lg");
        content.getChildren().addAll(StateMark.label(StateMark.Kind.ON, "Online"), mono);
        if (model.youConnection() != null) {
            content.getChildren().add(Blocks.field("Connection", model.youConnection(), false));
        }
        content.getChildren().add(Blocks.sentence(
                "This computer is not among your devices yet. A scan of your network records it.", true));
        Button terminal = Buttons.withIcon(Buttons.secondary("Open in Terminal"), Icon.TERMINAL);
        terminal.setOnAction(e -> ui.navigator().show(ViewIds.TERMINAL,
                new NavRequest.RunInTerminal("Get-NetIPConfiguration", false)));
        content.getChildren().add(Blocks.buttons(terminal));
    }

    private void openTerminal(String address) {
        ui.navigator().show(ViewIds.TERMINAL, new NavRequest.TerminalForDevice(address, "Test-NetConnection " + address));
    }

    private String when(java.time.Instant at) {
        if (at == null) {
            return null;
        }
        return when(at, ui.clock().instant(), ui.clock().getZone());
    }

    /** "30 Sep 2026, 09:31" and, within the last six days, "2 h ago" below it. */
    static String when(java.time.Instant at, java.time.Instant now, java.time.ZoneId zone) {
        String date = Formats.dateTime(at, zone);
        if (java.time.Duration.between(at, now).compareTo(java.time.Duration.ofDays(6)) < 0) {
            return date + "\n" + Formats.ago(at, now, zone);
        }
        return date;
    }

    /** Two-line row: mark, name over address, the status word on the right. */
    private static final class DeviceCell extends ListCell<Device> {
        @Override
        protected void updateItem(Device device, boolean empty) {
            super.updateItem(device, empty);
            setText(null);
            if (empty || device == null) {
                setGraphic(null);
                setAccessibleText(null);
                return;
            }
            NodeStatus status = DeviceStatus.of(device);
            Region mark = StateMark.of(DeviceStatus.mark(status));
            Label name = new Label(device.displayName());
            name.getStyleClass().add("ts-topology-device-name");
            name.setMinWidth(0);
            Label address = new Label(device.address());
            address.getStyleClass().addAll("ts-mono", "ts-topology-device-address");
            address.setMinWidth(0);
            VBox words = new VBox(2, name, address);
            words.setMinWidth(0);
            HBox.setHgrow(words, Priority.ALWAYS);
            Label word = new Label(DeviceStatus.word(status));
            word.getStyleClass().add("ts-topology-device-status");
            word.setMinWidth(Region.USE_PREF_SIZE);
            HBox row = new HBox(8, mark, words, word);
            row.setAlignment(Pos.CENTER_LEFT);
            row.setMinWidth(0);
            row.setPrefWidth(1);
            setGraphic(row);
            setAccessibleText(device.displayName() + ", " + device.address() + ", " + DeviceStatus.word(status));
        }
    }

    // For shots and tests -----------------------------------------------------------------------

    boolean loaded() {
        return loadedOnce && (loading == null || loading.done());
    }

    String selectedId() {
        return selectedId;
    }

    MapModel model() {
        return model;
    }

    boolean listOpen() {
        return listDrawer.isOpen();
    }

    boolean detailOpen() {
        return detailDrawer.isOpen();
    }

    TopologyScene scene() {
        return scene;
    }

    /** The Labels control of the toolbar; it drives the map. */
    SegmentedControl<LabelMode> labelsControl() {
        return labels;
    }

    /** Selects a node as a click on the map would, and moves the camera to it. */
    void selectNode(String id) {
        select(id, true);
    }
}
