package com.terrascope.dev;

import com.terrascope.core.EventBus;
import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.scan.PortState;
import com.terrascope.ui.kit.Banner;
import com.terrascope.ui.kit.BrandMark;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.Card;
import com.terrascope.ui.kit.Chip;
import com.terrascope.ui.kit.Choices;
import com.terrascope.ui.kit.DialogBox;
import com.terrascope.ui.kit.Drawer;
import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.FormField;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Glyph;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Icons;
import com.terrascope.ui.kit.Legend;
import com.terrascope.ui.kit.LoadingIndicator;
import com.terrascope.ui.kit.Problem;
import com.terrascope.ui.kit.SegmentedControl;
import com.terrascope.ui.kit.Spinner;
import com.terrascope.ui.kit.StatStrip;
import com.terrascope.ui.kit.StatTile;
import com.terrascope.ui.kit.StateMark;
import com.terrascope.ui.kit.Switch;
import com.terrascope.ui.kit.Tables;
import com.terrascope.ui.kit.Toolbars;
import com.terrascope.ui.kit.Tone;
import com.terrascope.ui.shell.ShellToasts;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Control;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.Slider;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.geometry.Orientation;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.time.Clock;
import java.util.List;
import java.util.Locale;

/**
 * The kit gallery: every component of {@code ui.kit} and every themed control in its states, on
 * pages of 1440 x 900 ({@code tools/snap.sh kit}). States that need a pointer or keyboard
 * (hover, pressed, focus ring) are forced through their pseudo-classes. JavaFX thread.
 */
final class KitGallery {

    private static final PseudoClass HOVER = PseudoClass.getPseudoClass("hover");
    private static final PseudoClass ARMED = PseudoClass.getPseudoClass("armed");
    private static final PseudoClass PRESSED = PseudoClass.getPseudoClass("pressed");
    private static final PseudoClass FOCUSED = PseudoClass.getPseudoClass("focused");
    private static final PseudoClass FOCUS_VISIBLE = PseudoClass.getPseudoClass("focus-visible");
    private static final PseudoClass FOCUS_WITHIN = PseudoClass.getPseudoClass("focus-within");

    private KitGallery() {
    }

    static void register() {
        Shots.register("kit-type", 1440, 900, KitGallery::typeAndColour);
        Shots.register("kit-buttons", 1440, 900, KitGallery::buttons);
        Shots.register("kit-inputs", 1440, 900, KitGallery::inputs);
        Shots.register("kit-selection", 1440, 900, KitGallery::selection);
        Shots.register("kit-data", 1440, 900, KitGallery::data);
        Shots.register("kit-feedback", 1440, 900, KitGallery::feedback);
        Shots.register("kit-surfaces", 1440, 900, KitGallery::surfaces);
    }

    // Pages -------------------------------------------------------------------------------------

    private static Parent typeAndColour() {
        VBox type = column(8);
        String[][] classes = {
                {"ts-display", "Display 30 Semilight — Sign in"},
                {"ts-stat", "Stat 28 Semilight — 12 482"},
                {"ts-title", "Title 20 Semibold — Scanner"},
                {"ts-section", "Section 14 Semibold — Top talkers"},
                {"ts-body", "Body 13 — Your network is filled in as the target."},
                {"ts-body-strong", "Body strong 13 Semibold — Start scan"},
                {"ts-caption", "Caption 12 — Recording: scans, devices, summaries"},
                {"ts-label", "LABEL 11 SEMIBOLD — DEVICES FOUND"},
                {"ts-mono", "Mono 12 — 192.168.1.42  A4:5E:60:C1:02:9F  443/tcp"},
                {"ts-mono-lg", "Mono 13 — 192.168.1.0/24"},
        };
        for (String[] c : classes) {
            Label label = new Label(c[1]);
            label.getStyleClass().add(c[0]);
            type.getChildren().add(label);
        }
        Label numbers = new Label("Formats: " + Formats.count(12_482) + " · " + Formats.compact(1_840_000) + " · "
                + Formats.bytes(12_500_000) + " · " + Formats.bitRate(2_400_000) + " · "
                + Formats.duration(java.time.Duration.ofSeconds(252)) + " · " + Formats.percent(0.46));
        numbers.getStyleClass().add("ts-body");
        Label mono = new Label("Mono grouping: " + Formats.count(1_000_000) + " packets, " + Formats.seconds(1_204_118_000L));
        mono.getStyleClass().add("ts-mono");
        type.getChildren().addAll(numbers, mono);

        VBox swatches = column(10);
        swatches.getChildren().addAll(
                swatchRow("Neutral", List.of("n0", "n25", "n50", "n100", "n200", "n300", "n400", "n500", "n600", "n700", "n800", "n900")),
                swatchRow("Accent", List.of("accent", "accent-hover", "accent-pressed", "accent-mark", "accent-subtle", "accent-muted", "accent-border", "focus")),
                swatchRow("Semantic", List.of("success", "success-bg", "warning", "warning-bg", "danger", "danger-bg", "info", "info-bg")),
                swatchRow("Families", List.of("viz-1", "viz-2", "viz-3", "viz-4", "viz-5", "viz-6", "viz-7", "viz-8")),
                swatchRow("Row tints", List.of("proto-tcp-bg", "proto-secure-bg", "proto-other-bg", "proto-names-bg", "proto-control-bg", "proto-udp-bg", "proto-web-bg", "proto-link-bg", "proto-problem-bg")));

        FlowPane icons = new FlowPane(6, 6);
        icons.setPrefWrapLength(620);
        for (Icon icon : Icon.values()) {
            Label label = new Label(icon.literal().substring(4), Icons.of(icon));
            label.getStyleClass().add("ts-caption");
            label.setMinWidth(116);
            label.setPrefWidth(116);
            label.setGraphicTextGap(6);
            icons.getChildren().add(label);
        }
        HBox brand = new HBox(12, BrandMark.node(24), BrandMark.node(48), title("TerraScope"));
        brand.setAlignment(Pos.CENTER_LEFT);
        VBox left = column(16, section("D1 Type"), type, section("Brand mark"), brand);
        VBox right = column(16, section("B Colour tokens"), swatches, section("I Icons (Feather, 16 px, -ts-icon)"), icons);
        return page("Kit — type, colour, icons", new HBox(48, left, right));
    }

    private static Parent buttons() {
        GridPane grid = new GridPane(16, 14);
        String[] states = {"Normal", "Hover", "Pressed", "Focus", "Disabled"};
        for (int i = 0; i < states.length; i++) {
            grid.add(caption(states[i]), i + 1, 0);
        }
        addButtonRow(grid, 1, "Secondary", () -> Buttons.secondary("Export…"));
        addButtonRow(grid, 2, "Primary", () -> Buttons.withIcon(Buttons.primary("Start scan"), Icon.PLAY));
        addButtonRow(grid, 3, "Ghost", () -> Buttons.ghost("Reset view"));
        addButtonRow(grid, 4, "Icon only", () -> Buttons.icon(Icon.FILTER, "Filter"));
        addButtonRow(grid, 5, "Danger", () -> Buttons.danger("Delete my data…"));
        addButtonRow(grid, 6, "Danger solid", () -> Buttons.dangerSolid("Delete account"));
        addButtonRow(grid, 7, "Compact", () -> Buttons.compact(Buttons.secondary("Apply")));
        addButtonRow(grid, 8, "Large", () -> Buttons.large(Buttons.primary("Sign in")));
        Button stop = Buttons.primary("Start scan");
        Buttons.asStop(stop, true, "Start scan", Icon.PLAY);
        grid.add(caption("Running: primary becomes Stop"), 0, 9);
        grid.add(stop, 1, 9);

        Hyperlink link = new Hyperlink("Create account");
        Hyperlink linkFocus = new Hyperlink("Open settings");
        force(linkFocus, FOCUS_VISIBLE);
        MenuButton menu = new MenuButton("Export");
        menu.getItems().addAll(new MenuItem("As JSON"), new MenuItem("As CSV"));
        MenuButton menuGhost = new MenuButton("", Icons.of(Icon.MORE_HORIZONTAL));
        menuGhost.getStyleClass().addAll("ts-btn-ghost", "ts-icon-only");
        menuGhost.setAccessibleText("More");
        HBox links = new HBox(16, link, linkFocus, menu, menuGhost);
        links.setAlignment(Pos.CENTER_LEFT);

        HBox toolbar = Toolbars.ruledBar(Buttons.withIcon(Buttons.primary("Start capture"), Icon.PLAY),
                Buttons.withIcon(Buttons.secondary("Open"), Icon.FOLDER),
                Buttons.withIcon(Buttons.secondary("Save"), Icon.SAVE),
                Toolbars.separator(), Buttons.icon(Icon.ZOOM_IN, "Zoom in"), Buttons.icon(Icon.ZOOM_OUT, "Zoom out"),
                Toolbars.spacer(), Buttons.icon(Icon.SIDEBAR, "Show panel"));
        toolbar.setStyle("-fx-background-color: -ts-surface;");
        return page("Kit — buttons (E)", column(24, grid, section("Links and menu buttons"), links,
                section("Toolbar (48 px, hairline below)"), toolbar));
    }

    private static Parent inputs() {
        GridPane grid = new GridPane(24, 16);
        TextField normal = field("192.168.1.0/24", "");
        TextField prompt = field("", "Search name, address, MAC");
        TextField hover = field("printer.lan", "");
        force(hover, HOVER);
        TextField focused = field("192.168.1.", "");
        force(focused, FOCUSED);
        TextField disabled = field("Not available", "");
        disabled.setDisable(true);
        TextField readOnly = field("C:\\Program Files (x86)\\Nmap\\nmap.exe", "");
        readOnly.setEditable(false);
        grid.addRow(0, labelled("Filled", normal), labelled("Prompt", prompt), labelled("Hover", hover));
        grid.addRow(1, labelled("Focused", focused), labelled("Disabled", disabled), labelled("Read only", readOnly));

        TextField bad = field("192.168.1.300", "");
        bad.getStyleClass().add("ts-mono");
        FormField invalid = new FormField("Target", bad);
        invalid.showError("\"192.168.1.300\" is not an address. Each part must be 0 to 255.");
        TextField filter = field("ip.addr == 192.168.1.42 && tls", "");
        filter.getStyleClass().add("ts-mono");
        FormField valid = new FormField("Display filter", filter);
        valid.showValid("Valid filter");
        TextField ports = field("top1000", "");
        ports.getStyleClass().add("ts-mono");
        FormField help = new FormField("Ports", ports);
        help.setHelp("Single ports, ranges or top100 / top1000 / all.");
        TextField invalidFocused = field("10.0.0.5-300", "");
        invalidFocused.getStyleClass().add("ts-mono");
        FormField invalidFocus = new FormField("Target, focused", invalidFocused);
        invalidFocus.showError("Ranges end at 255.");
        force(invalidFocused, FOCUSED);
        for (FormField f : List.of(invalid, valid, help, invalidFocus)) {
            f.setPrefWidth(380);
        }
        grid.addRow(2, invalid, valid, help);
        grid.add(invalidFocus, 0, 3);

        PasswordField password = new PasswordField();
        password.setText("terrascope");
        FormField pw = new FormField("Password", password);
        pw.setPrefWidth(380);
        TextArea area = new TextArea("Notes about this device.\nSecond line.");
        area.setPrefRowCount(3);
        area.setWrapText(true);
        FormField notes = new FormField("Notes", area);
        notes.setPrefWidth(380);
        TextArea areaFocused = new TextArea("Focused text area");
        areaFocused.setPrefRowCount(3);
        force(areaFocused, FOCUSED);
        FormField notesFocused = new FormField("Notes, focused", areaFocused);
        notesFocused.setPrefWidth(380);
        grid.add(pw, 1, 3);
        grid.add(notes, 2, 3);

        ComboBox<String> combo = Choices.combo(List.of("Wi-Fi", "Ethernet", "Loopback"), s -> s, "Wi-Fi");
        ComboBox<String> comboFocus = Choices.combo(List.of("Polite", "Normal", "Aggressive"), s -> s, "Polite");
        force(comboFocus, FOCUS_VISIBLE);
        ComboBox<String> comboDisabled = Choices.combo(List.of("Nmap"), s -> s, "Nmap");
        comboDisabled.setDisable(true);
        ChoiceBox<String> choice = new ChoiceBox<>();
        choice.getItems().addAll("Packets", "Bytes");
        choice.setValue("Packets");
        javafx.scene.control.Spinner<Integer> fontSize = new javafx.scene.control.Spinner<>(9, 24, 13);
        fontSize.setPrefWidth(120);
        HBox combos = new HBox(16, labelled("Combo", combo), labelled("Combo, focus", comboFocus),
                labelled("Combo, disabled", comboDisabled), labelled("Choice box", choice), labelled("Number", fontSize));
        return page("Kit — inputs and form fields (E)", column(20, grid, notesFocused, section("Combo, choice, number"), combos));
    }

    private static Parent selection() {
        SegmentedControl<String> period = new SegmentedControl<>(List.of("7 days", "30 days", "All time"), s -> s, "30 days");
        SegmentedControl<String> profile = new SegmentedControl<>(
                List.of("Ping sweep", "Quick", "Standard", "Deep", "Custom"), s -> s, "Standard");
        force(profile.segments().get(1), HOVER);
        SegmentedControl<String> engine = new SegmentedControl<>(List.of("Built-in", "Nmap"), s -> s, "Built-in");
        engine.setDisabled("Nmap", true);
        SegmentedControl<String> focus = new SegmentedControl<>(List.of("Key", "All"), s -> s, "Key");
        force(focus.segments().getFirst(), FOCUS_VISIBLE);
        VBox segmented = column(10, labelled("Segmented", period), labelled("Hover on Quick", profile),
                labelled("Nmap disabled", engine), labelled("Focus", focus));

        Switch on = new Switch(true);
        on.setAccessibleText("Scans");
        Switch off = new Switch(false);
        Switch focusSwitch = new Switch(true);
        force(focusSwitch, FOCUS_VISIBLE);
        Switch disabledSwitch = new Switch(false);
        disabledSwitch.setDisable(true);
        Switch hoverSwitch = new Switch(false);
        force(hoverSwitch, HOVER);
        VBox switches = column(10, row(caption("On"), on), row(caption("Off"), off), row(caption("Hover"), hoverSwitch),
                row(caption("Focus"), focusSwitch), row(caption("Disabled"), disabledSwitch));

        CheckBox unchecked = new CheckBox("Follow latest");
        CheckBox checked = new CheckBox("I will only scan networks I own");
        checked.setSelected(true);
        CheckBox indeterminate = new CheckBox("Some devices");
        indeterminate.setIndeterminate(true);
        CheckBox hoverBox = new CheckBox("Hover");
        force(hoverBox, HOVER);
        CheckBox focusBox = new CheckBox("Focus");
        focusBox.setSelected(true);
        force(focusBox, FOCUS_VISIBLE);
        CheckBox disabledBox = new CheckBox("Disabled");
        disabledBox.setDisable(true);
        CheckBox disabledChecked = new CheckBox("Disabled, checked");
        disabledChecked.setSelected(true);
        disabledChecked.setDisable(true);
        ToggleGroup radios = new ToggleGroup();
        RadioButton r1 = new RadioButton("Promiscuous");
        r1.setToggleGroup(radios);
        r1.setSelected(true);
        RadioButton r2 = new RadioButton("This computer only");
        r2.setToggleGroup(radios);
        RadioButton r3 = new RadioButton("Focus");
        force(r3, FOCUS_VISIBLE);
        VBox boxes = column(8, unchecked, checked, indeterminate, hoverBox, focusBox, disabledBox, disabledChecked, r1, r2, r3);

        TabPane tabs = new TabPane(new Tab("Ports 5"), new Tab("Services"), new Tab("TLS"), new Tab("Changes 2"));
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getTabs().forEach(t -> t.setContent(new StackPane(caption("Tab content"))));
        tabs.setPrefSize(520, 120);
        TabPane closable = new TabPane(new Tab("PowerShell 1"), new Tab("192.168.1.42"));
        closable.getStyleClass().add("ts-tabs-closable");
        closable.getTabs().forEach(t -> t.setContent(new StackPane(caption("Terminal"))));
        closable.setPrefSize(520, 100);
        TabPane focusedTabs = new TabPane(new Tab("Live"), new Tab("Protocols"));
        focusedTabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        force(focusedTabs, FOCUS_VISIBLE);
        focusedTabs.setPrefSize(520, 80);

        ProgressBar progress = new ProgressBar(142 / 254.0);
        progress.setPrefWidth(320);
        ProgressBar indeterminateBar = new ProgressBar(ProgressBar.INDETERMINATE_PROGRESS);
        indeterminateBar.setPrefWidth(320);
        Slider slider = new Slider(9, 24, 13);
        slider.setPrefWidth(320);
        VBox progressBox = column(10,
                row(progress, caption(Formats.ofTotal(142, 254, "addresses"))),
                row(indeterminateBar, caption("Reading capture file")),
                row(new Spinner(), caption("Spinner 16 px")),
                new LoadingIndicator("Loading devices"),
                labelled("Slider", slider));

        HBox top = new HBox(40, column(12, section("Segmented control"), segmented),
                column(12, section("Switch"), switches), column(12, section("Check box, radio"), boxes),
                column(12, section("Progress, spinner, slider"), progressBox));
        VBox tabsBox = column(12, section("Tabs (underline, 36 px)"), framed(tabs), framed(closable),
                caption("Tab pane, focus ring on the selected tab"), framed(focusedTabs));
        return page("Kit — selection, switches, tabs, progress (E)", column(28, top, tabsBox));
    }

    private static Parent data() {
        TableView<Device> table = Tables.standard(new TableView<>());
        table.getColumns().addAll(List.of(
                Tables.text("Device", Device::name, 220),
                Tables.mono("Address", Device::address, 15),
                Tables.text("Seen", Device::seen, 90),
                Tables.graphic("Status", d -> d, d -> d.online()
                        ? StateMark.label(StateMark.Kind.ON, "Online")
                        : d.isNew() ? StateMark.label(StateMark.Kind.NEW, "New") : StateMark.label(StateMark.Kind.OFF, "Offline"), 120),
                Tables.number("Ports", Device::ports, 6)));
        table.getItems().addAll(DEVICES);
        table.getSelectionModel().select(1);
        table.setPrefSize(560, 230);

        TableView<Device> dense = Tables.dense(new TableView<>());
        dense.getColumns().addAll(List.of(
                Tables.mono("Port", Device::address, 9),
                Tables.graphic("State", d -> d, d -> StateMark.port(d.state()), 130),
                Tables.text("Service", Device::name, 200),
                Tables.graphic("", d -> d, d -> d.isNew() ? Chip.table(Chip.Variant.NEW, "NEW") : new Region(), 70)));
        dense.getItems().addAll(PORTS);
        dense.getSelectionModel().select(0);
        force(dense, FOCUSED);
        dense.setPrefSize(560, 190);

        TableView<Packet> packets = packetTable();
        packets.setPrefSize(800, 274);

        TreeItem<String> rootItem = new TreeItem<>("Frame 1204: 66 bytes");
        rootItem.setExpanded(true);
        TreeItem<String> ip = new TreeItem<>("Internet Protocol Version 4, 192.168.1.42 > 142.250.7.3");
        ip.setExpanded(true);
        ip.getChildren().addAll(List.of(new TreeItem<>("Version: 4"), new TreeItem<>("Time to live: 64"),
                new TreeItem<>("Protocol: TCP (6)")));
        TreeItem<String> tcp = new TreeItem<>("Transmission Control Protocol, 51544 > 443");
        rootItem.getChildren().addAll(List.of(new TreeItem<>("Ethernet II"), ip, tcp));
        TreeView<String> tree = new TreeView<>(rootItem);
        tree.getStyleClass().add("ts-detail-tree");
        tree.getSelectionModel().select(ip);
        force(tree, FOCUSED);
        tree.setPrefSize(560, 140);

        VBox glyphs = column(4);
        for (ProtocolFamily family : ProtocolFamily.values()) {
            glyphs.getChildren().add(row(Glyph.family(family), new Label(family.label() + "  (" + Glyph.of(family).name()
                    .toLowerCase(Locale.ROOT).replace('_', ' ') + ")")));
        }
        VBox marks = column(4);
        for (StateMark.Kind kind : StateMark.Kind.values()) {
            marks.getChildren().add(StateMark.label(kind, kind.name().charAt(0) + kind.name().substring(1).toLowerCase(Locale.ROOT)));
        }
        VBox ports = column(4);
        for (PortState state : PortState.values()) {
            ports.getChildren().add(StateMark.port(state));
        }
        FlowPane chips = new FlowPane(8, 8,
                new Chip(Chip.Variant.SUCCESS, "Online"), new Chip(Chip.Variant.WARNING, "Check"),
                new Chip(Chip.Variant.DANGER, "Failed"), new Chip(Chip.Variant.INFO, "Opened file"),
                new Chip(Chip.Variant.NEUTRAL, "Cancelled"), new Chip(Chip.Variant.NEW, "NEW"),
                Chip.table(Chip.Variant.SUCCESS, "Valid"), Chip.table(Chip.Variant.DANGER, "Expired"),
                Chip.table(Chip.Variant.NEW, "NEW"), Chip.table(Chip.Variant.NEUTRAL, "Self-signed"));
        chips.setPrefWrapLength(560);

        Legend legend = new Legend("Legend");
        for (ProtocolFamily family : ProtocolFamily.values()) {
            legend.addFamily(family, Formats.percent(0.04 + family.ordinal() * 0.02));
        }
        StatStrip strip = new StatStrip(new StatTile("Scans run", "42", "+6 this week"),
                new StatTile("Devices found", "31", "3 new"), new StatTile("Open ports", "118", "4 newly open"),
                new StatTile("Packets", Formats.compact(1_840_000), "12 captures"));
        strip.setPrefWidth(800);

        VBox left = column(12, section("Table, 32 px rows, navigation selection"), table,
                section("Dense table, 26 px, data selection (focused)"), dense,
                section("Detail tree (focused selection)"), tree, section("Chips"), chips);
        HBox lists = new HBox(24, column(6, section("Family glyphs"), glyphs), column(6, section("State marks"), marks),
                column(6, section("Port states"), ports), column(6, section("Legend"), legend));
        VBox right = column(12, section("Packet list, 22 px, family tints, problem rows, selection (focused)"), packets,
                section("Stat strip"), strip, lists);
        return page("Kit — data (E, B4-B6)", new HBox(28, left, right));
    }

    private static Parent feedback() {
        Banner info = new Banner(Tone.INFO, "Opened from 192.168.1.42.");
        info.setClosable(() -> { });
        Banner success = new Banner(Tone.SUCCESS, "Saved. Settings apply at once.");
        Banner warning = new Banner(Tone.WARNING, "Nmap needs administrator rights for OS detection",
                "Run TerraScope as administrator, or scan without OS detection.");
        warning.setAction("Turn off OS detection", () -> { });
        Banner danger = new Banner(Tone.DANGER, "Packet capture needs Npcap. Install it, then come back.");
        danger.setAction("Check again", () -> { });
        VBox banners = column(10, info, success, warning, danger);
        banners.setPrefWidth(620);

        EmptyState empty = new EmptyState(Icon.CROSSHAIR, "Ready to scan",
                "Your network is filled in as the target. Start the scan to see which devices answer.");
        empty.setPrimaryAction("Start scan", () -> { });
        Card emptyCard = new Card();
        emptyCard.setContent(empty);
        emptyCard.setPrefSize(280, 300);

        EmptyState error = EmptyState.error(Problem.of(new IllegalStateException("Inventory store is closed")), () -> { });
        Card errorCard = new Card();
        errorCard.setContent(error);
        errorCard.setPrefSize(280, 340);

        Card loading = new Card("Top talkers");
        loading.showLoading("Loading talkers");
        loading.setPrefSize(210, 220);
        Card failed = new Card("Newly seen devices");
        failed.showError(new Problem("The device list could not be read.", "Try again in a moment.", ""), () -> { });
        failed.setPrefSize(210, 220);
        Card emptyInCard = new Card("Recent activity");
        emptyInCard.showEmpty(new EmptyState(Icon.CLOCK, "Nothing here yet", "Every scan, capture and device is remembered here."));
        emptyInCard.setPrefSize(210, 220);

        VBox toastLayer = new VBox();
        toastLayer.getStyleClass().add("ts-toast-layer");
        toastLayer.setStyle("-fx-padding: 0;");
        toastLayer.setAlignment(Pos.TOP_LEFT);
        ShellToasts toasts = new ShellToasts(toastLayer, new EventBus(), Clock.systemUTC());
        toasts.success("Scan finished. 31 devices, 3 new.");
        toasts.warning("Capture stopped at 1 000 000 packets.");
        toasts.error("The capture file could not be opened.", "Check that it is a .pcap or .pcapng file, then try again.");

        Label tooltip = new Label("Show panel (Ctrl+Shift+P)");
        tooltip.getStyleClass().add("tooltip");

        HBox cards = new HBox(16, loading, failed, emptyInCard);
        VBox left = column(16, section("Banner (inline)"), banners, section("Card states: loading, error, empty"), cards,
                section("Tooltip"), tooltip);
        VBox middle = column(16, section("Empty state in a card"), emptyCard, section("Error state, unexpected problem"), errorCard);
        VBox right = column(16, section("Toasts (max 3)"), toastLayer);
        return page("Kit — feedback (E, J)", new HBox(28, left, middle, right));
    }

    private static Parent surfaces() {
        Card plain = new Card("Network map");
        plain.setContent(caption("31 devices, 3 new"));
        plain.setPrefSize(180, 140);
        Card clickable = new Card("Clickable, hover");
        clickable.setOnOpen(() -> { });
        clickable.setContent(caption("Opens Topology"));
        force(clickable, HOVER);
        clickable.setPrefSize(180, 140);
        Card focusCard = new Card("Clickable, focus");
        focusCard.setOnOpen(() -> { });
        focusCard.setContent(caption("Enter or Space opens it"));
        force(focusCard, FOCUS_VISIBLE);
        focusCard.setPrefSize(180, 140);
        SegmentedControl<String> mode = new SegmentedControl<>(List.of("Packets", "Bytes"), s -> s, "Packets");
        Card withActions = new Card("Top protocols");
        withActions.setActions(mode);
        withActions.setContent(column(6, row(Glyph.family(ProtocolFamily.SECURE), new Label("Secure"), mono("46 %")),
                row(Glyph.family(ProtocolFamily.TCP), new Label("TCP"), mono("21 %"))));
        withActions.setPrefSize(270, 140);

        DialogBox dialog = new DialogBox("Scan a public address?")
                .text("203.0.113.10 is on the public internet, not on your local network. "
                        + "Continue only if this address is yours or you have permission to test it.");
        dialog.cancel("Cancel");
        dialog.confirm("Scan 203.0.113.10", () -> { });
        DialogBox destructive = new DialogBox("Delete my data?")
                .text("42 scans, 31 devices, 12 capture summaries and your usage history will be deleted. "
                        + "This cannot be undone.");
        TextField confirm = new TextField();
        confirm.setPromptText("Type DELETE");
        destructive.content(new FormField("Type DELETE to confirm", confirm));
        destructive.cancel("Cancel");
        destructive.confirmDanger("Delete my data", () -> { });

        Drawer drawer = new Drawer(Side.RIGHT, 340, "192.168.1.42", column(8,
                StateMark.label(StateMark.Kind.ON, "Online"), mono("A4:5E:60:C1:02:9F"),
                Buttons.secondary("Show on map"), Buttons.secondary("Open in Terminal")));
        drawer.setOpen(true);
        drawer.setStyle("-fx-padding: 0;");
        TableView<Device> behind = Tables.standard(new TableView<>());
        behind.getColumns().addAll(List.of(Tables.text("Device", Device::name, 200), Tables.mono("Address", Device::address, 15)));
        behind.getItems().addAll(DEVICES);
        HBox.setHgrow(behind, Priority.ALWAYS);
        HBox withDrawer = new HBox(behind, drawer);
        withDrawer.setPrefSize(820, 260);
        withDrawer.getStyleClass().add("ts-hairline-top");

        SplitPane split = new SplitPane(new StackPane(caption("Packet list")), new StackPane(caption("Detail")));
        split.setOrientation(Orientation.VERTICAL);
        split.setPrefSize(400, 200);
        split.setStyle("-fx-background-color: -ts-surface;");
        ScrollBar vertical = new ScrollBar();
        vertical.setOrientation(Orientation.VERTICAL);
        vertical.setPrefHeight(200);
        vertical.setVisibleAmount(30);
        ScrollBar horizontal = new ScrollBar();
        horizontal.setPrefWidth(300);
        horizontal.setVisibleAmount(30);
        horizontal.setValue(40);

        HBox cards = new HBox(16, plain, clickable, focusCard, withActions);
        VBox dialogs = column(16, dialog, destructive);
        VBox left = column(16, section("Cards: plain, clickable hover, clickable focus, with actions"), cards,
                section("Drawer, 340, beside the content"), withDrawer,
                section("Split pane, scroll bars"), row(framed(split), vertical, horizontal));
        return page("Kit — surfaces (D3, E)", new HBox(28, left, column(16, section("Dialogs (ts-dialog, 480)"), dialogs)));
    }

    // Packet table ------------------------------------------------------------------------------

    record Packet(int number, String time, String source, String destination, String protocol, ProtocolFamily family,
                  int length, String info, String problem) {
    }

    private static TableView<Packet> packetTable() {
        TableView<Packet> table = Tables.packet(new TableView<>());
        PseudoClass problem = PseudoClass.getPseudoClass("problem");
        table.setRowFactory(t -> new TableRow<>() {
            @Override
            protected void updateItem(Packet item, boolean empty) {
                super.updateItem(item, empty);
                for (ProtocolFamily family : ProtocolFamily.values()) {
                    pseudoClassStateChanged(PseudoClass.getPseudoClass(Glyph.rowPseudoClass(family)),
                            !empty && item != null && item.family() == family);
                }
                pseudoClassStateChanged(problem, !empty && item != null && item.problem() != null);
            }
        });
        var glyph = Tables.<Packet, Packet>graphic("", p -> p, p -> {
            Region g = Glyph.of(p.family()).node();
            g.setAccessibleText(p.family().label());
            return g;
        }, 20);
        glyph.getStyleClass().add("ts-glyph-cell");
        glyph.setResizable(false);
        glyph.setMinWidth(20);
        glyph.setMaxWidth(20);
        var info = Tables.<Packet, Packet>graphic("Info", p -> p, p -> {
            if (p.problem() == null) {
                Label text = new Label(p.info());
                text.setStyle("-fx-text-fill: -ts-row-fg; -fx-font-family: 'Consolas'; -fx-font-size: 12px;");
                return text;
            }
            Region mark = Glyph.TRIANGLE.mark();
            mark.getStyleClass().add("ts-problem-mark");
            Label reason = new Label("[" + p.problem() + "]");
            reason.getStyleClass().add("ts-problem-reason");
            Label text = new Label(p.info());
            text.setStyle("-fx-text-fill: -ts-row-fg; -fx-font-family: 'Consolas'; -fx-font-size: 12px;");
            HBox box = new HBox(6, mark, reason, text);
            box.setAlignment(Pos.CENTER_LEFT);
            return box;
        }, 300);
        table.getColumns().addAll(List.of(glyph,
                Tables.numeric("No.", Packet::number, n -> Integer.toString(n), 7),
                Tables.numeric("Time", Packet::time, s -> s, 12),
                Tables.mono("Source", Packet::source, 15),
                Tables.mono("Destination", Packet::destination, 15),
                Tables.mono("Protocol", Packet::protocol, 8),
                Tables.numeric("Length", Packet::length, n -> Integer.toString(n), 6),
                info));
        table.getItems().addAll(PACKETS);
        table.getSelectionModel().select(5);
        force(table, FOCUSED);
        return table;
    }

    private static final List<Packet> PACKETS = List.of(
            new Packet(1201, "1.204118", "192.168.1.42", "142.250.7.3", "TLS", ProtocolFamily.SECURE, 583, "Client Hello (SNI=www.google.com)", null),
            new Packet(1202, "1.204391", "142.250.7.3", "192.168.1.42", "TCP", ProtocolFamily.TCP, 66, "443 > 51544 [ACK] Seq=1 Ack=518", null),
            new Packet(1203, "1.211004", "192.168.1.42", "192.168.1.1", "DNS", ProtocolFamily.NAMES, 74, "Standard query A printer.lan", null),
            new Packet(1204, "1.231554", "192.168.1.42", "142.250.7.3", "TCP", ProtocolFamily.TCP, 66, "443 > 51544", "Retransmission"),
            new Packet(1205, "1.240100", "192.168.1.1", "192.168.1.42", "ICMP", ProtocolFamily.CONTROL, 98, "Echo (ping) reply id=0x0001", null),
            new Packet(1206, "1.250771", "192.168.1.77", "239.255.255.250", "SSDP", ProtocolFamily.WEB, 214, "M-SEARCH * HTTP/1.1", null),
            new Packet(1207, "1.251000", "a4:5e:60:c1:02:9f", "Broadcast", "ARP", ProtocolFamily.LINK, 60, "Who has 192.168.1.1? Tell 192.168.1.42", null),
            new Packet(1208, "1.262200", "192.168.1.42", "162.159.200.1", "NTP", ProtocolFamily.UDP, 90, "NTP Version 4, client", null),
            new Packet(1209, "1.270000", "192.168.1.30", "192.168.1.42", "HTTP", ProtocolFamily.WEB, 412, "HTTP/1.1 404 Not Found", null),
            new Packet(1210, "1.281000", "192.168.1.42", "192.168.1.30", "IPv4", ProtocolFamily.OTHER, 60, "Fragmented IP protocol", null),
            new Packet(1211, "1.290300", "192.168.1.42", "52.97.1.9", "TCP", ProtocolFamily.TCP, 54, "51600 > 443 [RST]", "Reset"));

    // Sample rows -------------------------------------------------------------------------------

    record Device(String name, String address, String seen, boolean online, boolean isNew, long ports, PortState state) {
    }

    private static final List<Device> DEVICES = List.of(
            new Device("gateway.lan", "192.168.1.1", "now", true, false, 3, PortState.OPEN),
            new Device("desk-pc.lan", "192.168.1.42", "now", true, false, 5, PortState.OPEN),
            new Device("—", "192.168.1.77", "09:14", true, true, 1, PortState.OPEN),
            new Device("Brother HL-L2350DW series network printer in the hallway", "192.168.1.30", "22 Sep", false, false, 5,
                    PortState.CLOSED),
            new Device("nas.lan", "192.168.1.20", "now", true, false, 12_482, PortState.OPEN));

    private static final List<Device> PORTS = List.of(
            new Device("ssh  OpenSSH 9.6", "22/tcp", "", true, false, 0, PortState.OPEN),
            new Device("msrpc", "135/tcp", "", true, false, 0, PortState.FILTERED),
            new Device("pop3s", "995/tcp", "", true, false, 0, PortState.CLOSED),
            new Device("https  nginx 1.24", "443/tcp", "", true, true, 0, PortState.OPEN),
            new Device("upnp", "1900/udp", "", true, false, 0, PortState.OPEN_FILTERED));

    // Helpers -----------------------------------------------------------------------------------

    private static void addButtonRow(GridPane grid, int row, String name, java.util.function.Supplier<Button> make) {
        grid.add(caption(name), 0, row);
        Button normal = make.get();
        Button hover = make.get();
        force(hover, HOVER);
        Button pressed = make.get();
        force(pressed, ARMED, PRESSED, HOVER);
        Button focus = make.get();
        force(focus, FOCUS_VISIBLE, FOCUSED);
        Button disabled = make.get();
        disabled.setDisable(true);
        grid.addRow(row, normal, hover, pressed, focus, disabled);
    }

    private static void force(Node node, PseudoClass... states) {
        for (PseudoClass state : states) {
            node.pseudoClassStateChanged(state, true);
        }
        if (node instanceof Control control) {
            control.skinProperty().addListener((obs, was, now) -> {
                for (PseudoClass state : states) {
                    node.pseudoClassStateChanged(state, true);
                }
            });
        }
    }

    private static HBox swatchRow(String name, List<String> tokens) {
        HBox row = new HBox(6);
        Label label = caption(name);
        label.setMinWidth(70);
        row.getChildren().add(label);
        for (String token : tokens) {
            Region swatch = new Region();
            swatch.setMinSize(44, 28);
            swatch.setPrefSize(44, 28);
            swatch.setStyle("-fx-background-color: -ts-n300, -ts-" + token + "; -fx-background-insets: 0, 1;"
                    + " -fx-background-radius: 4, 3;");
            Label tokenLabel = new Label(token);
            tokenLabel.setStyle("-fx-font-size: 11px; -fx-text-fill: -ts-text-secondary;");
            tokenLabel.setMaxWidth(50);
            VBox cell = new VBox(2, swatch, tokenLabel);
            cell.setPrefWidth(50);
            row.getChildren().add(cell);
        }
        return row;
    }

    private static TextField field(String text, String prompt) {
        TextField field = new TextField(text);
        field.setPromptText(prompt);
        field.setPrefWidth(300);
        return field;
    }

    private static VBox labelled(String name, Node node) {
        Label label = new Label(name.toUpperCase(Locale.ROOT));
        label.getStyleClass().add("ts-label");
        return new VBox(4, label, node);
    }

    private static Node framed(Region node) {
        StackPane frame = new StackPane(node);
        frame.setStyle("-fx-background-color: -ts-border, -ts-surface; -fx-background-insets: 0, 1; -fx-padding: 1;");
        frame.setMaxWidth(Region.USE_PREF_SIZE);
        frame.setMaxHeight(Region.USE_PREF_SIZE);
        return frame;
    }

    private static HBox row(Node... nodes) {
        HBox row = new HBox(8, nodes);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private static VBox column(double gap, Node... nodes) {
        VBox column = new VBox(gap, nodes);
        column.setFillWidth(false);
        return column;
    }

    private static Label caption(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("ts-caption");
        return label;
    }

    private static Label mono(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("ts-mono");
        return label;
    }

    private static Label section(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("ts-section");
        return label;
    }

    private static Label title(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("ts-title");
        return label;
    }

    private static Parent page(String heading, Node body) {
        VBox page = new VBox(20, title(heading), body);
        page.setPadding(new Insets(24));
        page.setStyle("-fx-background-color: -ts-bg;");
        return page;
    }
}
