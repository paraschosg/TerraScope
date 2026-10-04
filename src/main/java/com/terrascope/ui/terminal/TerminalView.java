package com.terrascope.ui.terminal;

import com.terrascope.core.Events.SettingsChanged;
import com.terrascope.core.Events.SignedOut;
import com.terrascope.core.Fx;
import com.terrascope.core.Subscription;
import com.terrascope.model.Availability;
import com.terrascope.model.account.UserSettings;
import com.terrascope.model.net.NetworkContext;
import com.terrascope.service.TerminalException;
import com.terrascope.service.TerminalOptions;
import com.terrascope.service.TerminalSession;
import com.terrascope.ui.kit.Banner;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.Drawer;
import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Icons;
import com.terrascope.ui.kit.StatePane;
import com.terrascope.ui.kit.Tips;
import com.terrascope.ui.kit.Tone;
import com.terrascope.ui.kit.UiWork;
import com.terrascope.ui.shell.Command;
import com.terrascope.ui.shell.CommandTarget;
import com.terrascope.ui.shell.NavRequest;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Tabbed PowerShell terminals (DESIGN §F6): a tab bar with a "+" and the recording notice, the
 * terminal of the selected tab on {@code -ts-term-bg} with 12 px around it, and the quick-commands
 * panel (300, Ctrl+Shift+P) whose commands are typed onto the prompt and never run by themselves.
 * Tabs whose shell ends close by themselves; every terminal is disposed at sign-out and in
 * {@link #dispose()}.
 */
public final class TerminalView implements View, CommandTarget {

    static final double PANEL_WIDTH = 300;
    static final String NOT_RECORDED = "Commands are not recorded";
    static final String RECORDED = "Commands are recorded to your account";
    static final String NOTHING_RUNS = "Nothing runs until you press Enter.";

    /** One open terminal. */
    final class Tab {
        final TerminalSession session;
        final String title;
        final String address;
        final HBox header;
        final Label label;
        final VBox host;
        boolean closing;

        Tab(TerminalSession session, String title, String address) {
            this.session = session;
            this.title = title;
            this.address = address;
            label = new Label(title);
            label.getStyleClass().add("ts-term-tab-label");
            label.setMinWidth(0);
            Button close = Buttons.icon(Icon.X, "Close " + title);
            close.getStyleClass().add("ts-term-tab-close");
            close.setFocusTraversable(false);
            close.setOnAction(e -> close(this));
            header = new HBox(label, close);
            header.getStyleClass().add("ts-term-tab");
            header.setAlignment(Pos.CENTER_LEFT);
            header.setMinWidth(0);
            header.setMaxWidth(220);
            header.setFocusTraversable(true);
            header.setAccessibleRole(AccessibleRole.TAB_ITEM);
            header.setAccessibleText(title);
            header.setOnMouseClicked(e -> {
                if (e.getButton() == MouseButton.PRIMARY) {
                    select(this);
                } else if (e.getButton() == MouseButton.MIDDLE) {
                    close(this);
                }
            });
            header.setOnKeyPressed(e -> {
                if (e.getCode() == KeyCode.ENTER || e.getCode() == KeyCode.SPACE) {
                    e.consume();
                    select(this);
                } else if (e.getCode() == KeyCode.DELETE) {
                    e.consume();
                    close(this);
                }
            });
            StackPane frame = new StackPane();
            frame.getStyleClass().add("ts-term-host");
            frame.setMinSize(0, 0);
            Node terminal = session.node();
            if (terminal instanceof Region region) {
                region.setMinSize(0, 0);
                region.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
            }
            frame.getChildren().add(terminal);
            VBox.setVgrow(frame, Priority.ALWAYS);
            host = new VBox(frame);
            host.getStyleClass().add("ts-term-page");
            host.setMinSize(0, 0);
        }

        void notice(String text) {
            Banner banner = new Banner(Tone.INFO, text);
            banner.getStyleClass().add("ts-term-notice-banner");
            banner.setClosable(() -> host.getChildren().remove(banner));
            host.getChildren().addFirst(banner);
        }
    }

    private final UiContext ui;
    private final UiWork.Scope work;
    private final List<Subscription> subscriptions = new ArrayList<>();
    private final BorderPane root = new BorderPane();
    private final HBox tabStrip = new HBox();
    private final Button add = Buttons.icon(Icon.PLUS, "Open another terminal");
    private final Label recording = new Label();
    private final ToggleButton panelToggle = Buttons.iconToggle(Icon.SIDEBAR, "Quick commands (Ctrl+Shift+P)");
    private final StackPane pages = new StackPane();
    private final StatePane body = new StatePane(pages);
    private final Drawer panel;
    private final List<Button> inserts = new ArrayList<>();
    private final List<Tab> tabs = new ArrayList<>();
    private final List<NavRequest> waiting = new ArrayList<>();

    private Tab active;
    private Availability availability;
    private UiWork.Handle checking;
    private volatile NetworkContext context;
    private int opened;
    private boolean shown;
    private boolean disposed;

    public TerminalView(UiContext ui) {
        this.ui = Objects.requireNonNull(ui);
        this.work = new UiWork.Scope(ui.toasts());

        add.setOnAction(e -> openTab(null, null));
        recording.getStyleClass().add("ts-term-recording");
        recording.setMinWidth(0);
        Tips.install(recording, "Change this in Account & Settings, Privacy & recording.");
        showRecording(ui.app().settings().current());
        tabStrip.getStyleClass().add("ts-term-strip");
        tabStrip.setMinWidth(0);
        tabStrip.setAlignment(Pos.CENTER_LEFT);
        tabStrip.setAccessibleRole(AccessibleRole.TAB_PANE);
        tabStrip.setAccessibleText("Terminals");
        HBox.setHgrow(tabStrip, Priority.SOMETIMES);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        spacer.setMinWidth(8);
        HBox bar = new HBox(tabStrip, add, spacer, recording, panelToggle);
        bar.getStyleClass().add("ts-term-tabbar");
        bar.setAlignment(Pos.CENTER_LEFT);

        Node quick = quickCommands();
        panel = new Drawer(Side.RIGHT, PANEL_WIDTH, "Quick commands", quick);
        quick.getStyleClass().remove("ts-drawer-body");
        panel.setOpen(true);
        panelToggle.selectedProperty().bindBidirectional(panel.openProperty());

        pages.getStyleClass().add("ts-term-area");
        pages.setMinSize(0, 0);
        body.setMinSize(0, 0);
        HBox.setHgrow(body, Priority.ALWAYS);
        HBox center = new HBox(body, panel);
        center.setMinSize(0, 0);
        root.setTop(bar);
        root.setCenter(center);
        root.getStyleClass().add("ts-terminal-view");
        root.setMinSize(0, 0);
        root.getStylesheets().add(Objects.requireNonNull(TerminalView.class.getResource("terminal.css")).toExternalForm());

        subscriptions.add(ui.app().events().subscribe(SettingsChanged.class,
                Fx.on(changed -> showRecording(changed.settings()))));
        subscriptions.add(ui.app().events().subscribe(SignedOut.class, Fx.on(out -> closeAll())));
    }

    @Override
    public String id() {
        return ViewIds.TERMINAL;
    }

    @Override
    public String title() {
        return "Terminal";
    }

    @Override
    public Node node() {
        return root;
    }

    @Override
    public void onShown() {
        shown = true;
        if (availability == null) {
            checkAvailability();
        } else {
            focusActive();
        }
    }

    @Override
    public void onHidden() {
        shown = false;
    }

    @Override
    public void accept(NavRequest request) {
        if (!(request instanceof NavRequest.RunInTerminal) && !(request instanceof NavRequest.TerminalForDevice)) {
            return;
        }
        if (availability == null) {
            waiting.add(request);
            return;
        }
        if (!availability.available()) {
            return;
        }
        switch (request) {
            case NavRequest.RunInTerminal run -> {
                Tab tab = active != null ? active : openTab(null, null);
                if (tab != null && run.commandLine() != null) {
                    tab.session.sendText(run.commandLine() + (run.submit() ? "\r" : ""));
                    focusActive();
                }
            }
            case NavRequest.TerminalForDevice device -> {
                Tab tab = openTab(device.address(), device.address());
                if (tab != null) {
                    tab.notice("Opened from " + device.address() + ".");
                    if (device.commandLine() != null && !device.commandLine().isBlank()) {
                        tab.session.sendText(device.commandLine());
                    }
                    focusActive();
                }
            }
            default -> {
            }
        }
    }

    @Override
    public boolean handle(Command command) {
        switch (command) {
            case TOGGLE_PANEL -> {
                panel.toggle();
                if (!panel.isOpen()) {
                    focusActive();
                }
                return true;
            }
            case CLOSE -> {
                if (panel.isOpen() && focusInside(panel)) {
                    panel.setOpen(false);
                    focusActive();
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
        closeAll();
        work.close();
        subscriptions.forEach(Subscription::close);
        subscriptions.clear();
    }

    // Availability ------------------------------------------------------------------------------

    private void checkAvailability() {
        if (checking != null && !checking.done()) {
            return;
        }
        body.showLoading("Starting PowerShell");
        checking = work.run(() -> {
            if (context == null) {
                try {
                    context = ui.app().network().context();
                } catch (RuntimeException ignored) {
                    // The gateway only fills in quick commands; 127.0.0.1 stands in.
                }
            }
            return ui.app().terminals().availability();
        }, found -> {
            availability = found;
            if (!found.available()) {
                showUnavailable(found.reason());
                waiting.clear();
                return;
            }
            body.showContent();
            List<NavRequest> requests = List.copyOf(waiting);
            waiting.clear();
            if (tabs.isEmpty() && requests.stream().noneMatch(r -> r instanceof NavRequest.TerminalForDevice)) {
                openTab(null, null);
            }
            requests.forEach(this::accept);
            focusActive();
        }, problem -> {
            availability = Availability.missing("Terminal", problem.message(), problem.advice());
            showUnavailable(problem.message());
        });
    }

    private void showUnavailable(String reason) {
        EmptyState empty = new EmptyState(Icon.TERMINAL, "PowerShell could not be started",
                "TerraScope looked for powershell.exe. Set the path in Settings, Engines.");
        empty.markAsProblem();
        if (reason != null && !reason.isBlank()) {
            empty.setDetail(reason);
        }
        empty.setPrimaryAction("Open settings", () -> ui.navigator().show(ViewIds.ACCOUNT,
                new NavRequest.ShowSettings(NavRequest.ShowSettings.Category.ENGINES)));
        body.showEmpty(empty);
        add.setDisable(true);
        inserts.forEach(b -> b.setDisable(true));
    }

    private void showNoTerminal() {
        EmptyState empty = new EmptyState(Icon.TERMINAL, "No terminal open",
                "Open a PowerShell terminal to try the quick commands or your own.");
        empty.setPrimaryAction("Open terminal", () -> openTab(null, null));
        body.showEmpty(empty);
    }

    // Tabs --------------------------------------------------------------------------------------

    /** Opens a terminal; null when it could not be opened (a toast or the empty state says why). */
    private Tab openTab(String title, String address) {
        if (disposed) {
            return null;
        }
        String name = title != null ? title : "PowerShell " + (++opened);
        TerminalSession session;
        try {
            session = ui.app().terminals().open(new TerminalOptions("", null, Map.of(), name));
        } catch (TerminalException e) {
            if (tabs.isEmpty()) {
                availability = Availability.missing("Terminal", e.getMessage(), e.advice());
                showUnavailable(e.getMessage());
            } else {
                ui.toasts().error(e);
            }
            return null;
        }
        Tab tab = new Tab(session, name, address);
        tabs.add(tab);
        tabStrip.getChildren().add(tab.header);
        pages.getChildren().add(tab.host);
        body.showContent();
        session.onExit(code -> Fx.run(() -> exited(tab, code)));
        select(tab);
        return tab;
    }

    private void select(Tab tab) {
        active = tab;
        for (Tab each : tabs) {
            boolean selected = each == tab;
            each.host.setVisible(selected);
            if (selected) {
                if (!each.header.getStyleClass().contains("ts-selected")) {
                    each.header.getStyleClass().add("ts-selected");
                }
                each.host.toFront();
            } else {
                each.header.getStyleClass().remove("ts-selected");
            }
            each.header.setAccessibleText(each.title + (selected ? ", selected" : ""));
        }
        focusActive();
    }

    private void close(Tab tab) {
        if (!tabs.contains(tab)) {
            return;
        }
        tab.closing = true;
        remove(tab);
        tab.session.dispose();
    }

    private void exited(Tab tab, int code) {
        if (tab.closing || !tabs.contains(tab)) {
            return;
        }
        tab.closing = true;
        remove(tab);
        tab.session.dispose();
        if (code == -1 && tabs.isEmpty()) {
            availability = Availability.missing("Terminal", "", "");
            showUnavailable(null);
        } else if (code == -1) {
            ui.toasts().error(tab.title + ": PowerShell could not be started.",
                    "Set the path in Settings, Engines.");
        } else {
            ui.toasts().info(exitMessage(tab.title, code));
        }
    }

    static String exitMessage(String title, int code) {
        return title + " closed: PowerShell ended with exit code " + code + ".";
    }

    private void remove(Tab tab) {
        int index = tabs.indexOf(tab);
        tabs.remove(tab);
        tabStrip.getChildren().remove(tab.header);
        pages.getChildren().remove(tab.host);
        if (active == tab) {
            active = null;
            if (!tabs.isEmpty()) {
                select(tabs.get(Math.min(index, tabs.size() - 1)));
            }
        }
        if (tabs.isEmpty() && !disposed && availability != null && availability.available()) {
            showNoTerminal();
        }
    }

    private void closeAll() {
        for (Tab tab : List.copyOf(tabs)) {
            tab.closing = true;
            tabs.remove(tab);
            tabStrip.getChildren().remove(tab.header);
            pages.getChildren().remove(tab.host);
            try {
                tab.session.dispose();
            } catch (RuntimeException e) {
                System.getLogger(TerminalView.class.getName()).log(System.Logger.Level.WARNING,
                        "Closing a terminal failed", e);
            }
        }
        active = null;
    }

    private void focusActive() {
        Tab tab = active;
        if (tab != null && shown) {
            Fx.later(() -> {
                if (active == tab && !tab.closing) {
                    tab.session.requestFocus();
                }
            });
        }
    }

    private static boolean focusInside(Node container) {
        if (container.getScene() == null) {
            return false;
        }
        for (Node node = container.getScene().getFocusOwner(); node != null; node = node.getParent()) {
            if (node == container) {
                return true;
            }
        }
        return false;
    }

    // Recording notice --------------------------------------------------------------------------

    private void showRecording(UserSettings settings) {
        boolean recorded = settings.recordTerminalCommands();
        recording.setText(noticeText(recorded));
        recording.setGraphic(Icons.of(recorded ? Icon.EYE : Icon.LOCK));
        recording.setAccessibleText(noticeText(recorded));
    }

    static String noticeText(boolean recorded) {
        return recorded ? RECORDED : NOT_RECORDED;
    }

    // Quick commands ----------------------------------------------------------------------------

    private Node quickCommands() {
        VBox content = new VBox(16);
        content.getStyleClass().add("ts-quick");
        Label note = new Label(NOTHING_RUNS, Icons.of(Icon.INFO));
        note.getStyleClass().add("ts-quick-note");
        note.setWrapText(true);
        note.setMinHeight(Region.USE_PREF_SIZE);
        content.getChildren().add(note);
        for (QuickCommands.Group group : QuickCommands.GROUPS) {
            Label heading = new Label(group.title().toUpperCase(java.util.Locale.ROOT));
            heading.getStyleClass().add("ts-label");
            VBox rows = new VBox(2, heading);
            rows.getStyleClass().add("ts-quick-group");
            for (QuickCommands.Entry entry : group.entries()) {
                rows.getChildren().add(commandButton(entry));
            }
            content.getChildren().add(rows);
        }
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("ts-quick-scroll");
        return scroll;
    }

    private Button commandButton(QuickCommands.Entry entry) {
        Label title = new Label(entry.title());
        title.getStyleClass().add("ts-quick-title");
        title.setMinWidth(0);
        Label line = new Label(entry.template().replace(QuickCommands.PLACEHOLDER, "<address>"));
        line.getStyleClass().addAll("ts-mono", "ts-quick-line");
        line.setMinWidth(0);
        VBox words = new VBox(2, title, line);
        words.setMinWidth(0);
        HBox.setHgrow(words, Priority.ALWAYS);
        Node icon = Icons.of(Icon.CORNER_DOWN_RIGHT);
        HBox graphic = new HBox(8, words, icon);
        graphic.setAlignment(Pos.CENTER_LEFT);
        Button button = Buttons.ghost("");
        button.getStyleClass().add("ts-quick-command");
        button.setGraphic(graphic);
        button.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        button.setMaxWidth(Double.MAX_VALUE);
        button.setMinWidth(0);
        graphic.setMinWidth(0);
        button.setAccessibleText("Insert " + entry.title() + ": " + entry.template().replace(QuickCommands.PLACEHOLDER, "address")
                + ". " + NOTHING_RUNS);
        Tips.install(button, "Types “" + line.getText() + "” at the prompt. " + NOTHING_RUNS);
        button.setOnAction(e -> insert(entry));
        inserts.add(button);
        return button;
    }

    private void insert(QuickCommands.Entry entry) {
        if (availability == null || !availability.available()) {
            return;
        }
        Tab tab = active != null ? active : openTab(null, null);
        if (tab == null) {
            return;
        }
        tab.session.sendText(entry.line(addressFor(tab)));
        focusActive();
    }

    private String addressFor(Tab tab) {
        if (tab.address != null) {
            return tab.address;
        }
        NetworkContext known = context;
        return known == null ? null : known.defaultGateway();
    }

    // For shots and tests -----------------------------------------------------------------------

    List<Tab> tabs() {
        return List.copyOf(tabs);
    }

    Tab active() {
        return active;
    }

    boolean ready() {
        return availability != null;
    }

    boolean unavailable() {
        return availability != null && !availability.available() && body.getState() == StatePane.State.EMPTY;
    }

    boolean panelOpen() {
        return panel.isOpen();
    }

    String recordingText() {
        return recording.getText();
    }

    void insertFirst(int group, int entry) {
        insert(QuickCommands.GROUPS.get(group).entries().get(entry));
    }

    void closeActive() {
        if (active != null) {
            close(active);
        }
    }
}
