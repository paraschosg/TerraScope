package com.terrascope.ui.shell;

import com.terrascope.core.AppContext;
import com.terrascope.core.Events.AccountUpdated;
import com.terrascope.core.Events.ViewHidden;
import com.terrascope.core.Events.ViewShown;
import com.terrascope.core.Fx;
import com.terrascope.core.Subscription;
import com.terrascope.model.account.UserAccount;
import com.terrascope.ui.auth.AuthorizedUseNotice;
import com.terrascope.ui.kit.BrandMark;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Icons;
import com.terrascope.ui.kit.Motion;
import com.terrascope.ui.kit.Problem;
import com.terrascope.ui.kit.Tips;
import com.terrascope.ui.kit.Toolbars;
import com.terrascope.ui.kit.UiWork;
import javafx.animation.Animation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.lang.System.Logger.Level;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * The main window's content once someone is signed in (DESIGN §F): sidebar, top bar with the
 * account menu, content area, status bar, toasts and dialogs. Implements {@link Navigator}.
 *
 * <p>Screens are created lazily, once per session, through {@link Screen#create}. Their lifecycle:
 * {@code onShown} then {@code accept(request)} when navigated to, {@code onHidden} when left,
 * {@code dispose} when the shell is disposed; {@code ViewShown} and {@code ViewHidden} (with the
 * time actually shown) are published for each. A screen whose constructor, {@code node()} or
 * {@code onShown} throws is replaced by an error state with "Try again"; the shell keeps working.
 *
 * <p>Shortcuts: Ctrl+1..9 and Ctrl+0 for the first ten screens, Ctrl+B sidebar, Ctrl+Enter / Ctrl+E / Ctrl+/ / Ctrl+Shift+P /
 * Esc as {@link Command}s for screens that implement {@link CommandTarget}. While a dialog is
 * open only the dialog takes keys.
 *
 * <p>Create, use and dispose on the JavaFX thread.
 */
public final class MainShell implements Navigator {

    public static final double SIDEBAR_WIDTH = 232;
    public static final double SIDEBAR_COLLAPSED_WIDTH = 56;
    /** Below this window width the sidebar collapses by itself. */
    public static final double AUTO_COLLAPSE_BELOW = 1280;

    private static final System.Logger LOG = System.getLogger(MainShell.class.getName());

    private final AppContext app;
    private final Clock clock;
    private final List<Screen> screens;
    private final Map<String, Slot> slots = new LinkedHashMap<>();
    private final StackPane root = new StackPane();
    private final StackPane content = new StackPane();
    private final VBox toastLayer = new VBox();
    private final StackPane dialogLayer = new StackPane();
    private final ShellToasts toasts;
    private final ShellDialogs dialogs;
    private final UiContext ui;
    private final StatusBar statusBar;
    private final VBox sidebar = new VBox();
    private final Label brandName = new Label("TerraScope");
    private final ToggleGroup navGroup = new ToggleGroup();
    private final Map<String, ToggleButton> navItems = new LinkedHashMap<>();
    private final Button collapseButton;
    private final Label title = new Label();
    private final MenuButton account = new MenuButton();
    private final Label avatar = new Label();
    private final List<Subscription> subscriptions = new ArrayList<>();
    private final UiWork.Scope work;

    private String current;
    private Boolean userCollapsed;
    private boolean collapsed;
    private Animation sidebarMotion;
    private boolean started;
    private boolean disposed;

    /** The shell with the screens of {@link Screen#ALL}. */
    public MainShell(AppContext app, Clock clock) {
        this(app, clock, Screen.ALL);
    }

    /** With other screens; tests and snapshot shots use this. */
    public MainShell(AppContext app, Clock clock, List<Screen> screens) {
        Fx.requireFxThread();
        this.app = Objects.requireNonNull(app);
        this.clock = Objects.requireNonNull(clock);
        this.screens = List.copyOf(screens);
        for (Screen screen : this.screens) {
            slots.put(screen.id(), new Slot(screen));
        }
        toasts = new ShellToasts(toastLayer, app.events(), clock);
        dialogs = new ShellDialogs(dialogLayer);
        ui = new UiContext(app, this, toasts, dialogs, clock);
        work = new UiWork.Scope(toasts);
        statusBar = new StatusBar(app);
        collapseButton = Buttons.icon(Icon.CHEVRONS_LEFT, "Collapse sidebar");

        buildSidebar();
        BorderPane frame = new BorderPane();
        frame.setLeft(sidebar);
        content.getStyleClass().add("ts-content");
        content.setMinSize(0, 0);
        VBox main = new VBox(buildTopBar(), content);
        VBox.setVgrow(content, Priority.ALWAYS);
        main.setMinWidth(0);
        frame.setCenter(main);
        frame.setBottom(statusBar.node());

        toastLayer.getStyleClass().add("ts-toast-layer");
        toastLayer.setPickOnBounds(false);
        toastLayer.setAlignment(Pos.BOTTOM_RIGHT);
        toastLayer.setFillWidth(false);
        dialogLayer.getStyleClass().add("ts-dialog-layer");

        root.getStyleClass().add("ts-shell");
        root.getChildren().addAll(frame, toastLayer, dialogLayer);
        root.addEventFilter(KeyEvent.KEY_PRESSED, this::shortcut);
        root.widthProperty().addListener((obs, was, now) -> applyCollapse(false));

        subscriptions.add(Motion.follow(app.settings(), app.events()));
        subscriptions.add(app.events().subscribe(AccountUpdated.class, Fx.on(e -> showAccount(e.user()))));
        app.accounts().current().ifPresent(session -> showAccount(session.user()));
    }

    /** The node to put in the window. */
    public Parent node() {
        return root;
    }

    public UiContext ui() {
        return ui;
    }

    public ShellToasts toasts() {
        return toasts;
    }

    public ShellDialogs dialogs() {
        return dialogs;
    }

    /**
     * Shows the first screen and then the authorised-use notice if this account has not
     * acknowledged it yet. Call once, after the node is in a scene.
     */
    public void start(String firstViewId) {
        Fx.requireFxThread();
        if (started) {
            return;
        }
        started = true;
        applyCollapse(true);
        show(firstViewId);
        try {
            new AuthorizedUseNotice(ui).showIfNeeded();
        } catch (RuntimeException | LinkageError e) {
            LOG.log(Level.ERROR, "The authorised-use notice failed", e);
            toasts.error("The authorised-use notice could not be shown.", Problem.UNEXPECTED_ADVICE);
        }
    }

    @Override
    public void show(String viewId) {
        show(viewId, null);
    }

    @Override
    public void show(String viewId, NavRequest request) {
        Fx.requireFxThread();
        if (disposed) {
            return;
        }
        Slot target = slots.get(viewId);
        if (target == null) {
            LOG.log(Level.WARNING, "No screen with id " + viewId);
            return;
        }
        if (viewId.equals(current)) {
            if (request != null) {
                deliver(target, request);
            }
            return;
        }
        Instant now = clock.instant();
        Slot leaving = current == null ? null : slots.get(current);
        if (leaving != null) {
            leaving.hide(now);
        }
        current = viewId;
        title.setText(target.title());
        ToggleButton item = navItems.get(viewId);
        if (item != null) {
            item.setSelected(true);
        }
        target.ensureCreated();
        swapContent(target.displayNode());
        target.shown(now);
        if (request != null) {
            deliver(target, request);
        }
    }

    @Override
    public String current() {
        return current;
    }

    /** The created view of a screen, if it was created and did not fail. */
    public java.util.Optional<View> view(String viewId) {
        Slot slot = slots.get(viewId);
        return slot == null || slot.failed() ? java.util.Optional.empty() : java.util.Optional.ofNullable(slot.view);
    }

    /** True when the screen failed and shows the error state. */
    public boolean failed(String viewId) {
        Slot slot = slots.get(viewId);
        return slot != null && slot.failed();
    }

    /** Sends a command as the shortcut would. Returns true when a screen handled it. */
    public boolean command(Command command) {
        Fx.requireFxThread();
        String owner = switch (command) {
            case START_SCAN -> ViewIds.SCANNER;
            case TOGGLE_CAPTURE, FOCUS_DISPLAY_FILTER -> ViewIds.CAPTURE;
            case TOGGLE_PANEL, CLOSE -> current;
        };
        if (owner == null || !slots.containsKey(owner)) {
            return false;
        }
        if (!owner.equals(current)) {
            show(owner);
        }
        Slot slot = slots.get(owner);
        if (slot.view instanceof CommandTarget target && !slot.failed()) {
            try {
                return target.handle(command);
            } catch (RuntimeException e) {
                slot.report("handling " + command, e);
            }
        }
        return false;
    }

    /** Ctrl+B. {@code null} returns to automatic (collapsed below 1280 px). */
    public void setSidebarCollapsed(Boolean collapsed) {
        userCollapsed = collapsed;
        applyCollapse(false);
    }

    public boolean sidebarCollapsed() {
        return collapsed;
    }

    public void toggleSidebar() {
        setSidebarCollapsed(!collapsed);
    }

    /**
     * Hides the current screen (publishing {@code ViewHidden}), disposes every screen, toasts,
     * dialogs and timers. Running scans and captures are the services' business. Idempotent.
     */
    public void dispose() {
        Fx.requireFxThread();
        if (disposed) {
            return;
        }
        Slot leaving = current == null ? null : slots.get(current);
        if (leaving != null) {
            leaving.hide(clock.instant());
        }
        current = null;
        disposed = true;
        dialogs.closeAll();
        toasts.dispose();
        statusBar.dispose();
        work.close();
        for (Slot slot : slots.values()) {
            slot.dispose();
        }
        subscriptions.forEach(Subscription::close);
        subscriptions.clear();
        if (sidebarMotion != null) {
            sidebarMotion.stop();
        }
        content.getChildren().clear();
    }

    // Layout ------------------------------------------------------------------------------------

    private void buildSidebar() {
        sidebar.getStyleClass().add("ts-sidebar");
        sidebar.setMinWidth(SIDEBAR_WIDTH);
        sidebar.setPrefWidth(SIDEBAR_WIDTH);
        sidebar.setMaxWidth(SIDEBAR_WIDTH);
        brandName.getStyleClass().add("ts-brand-name");
        HBox brand = new HBox(BrandMark.node(24), brandName);
        brand.getStyleClass().add("ts-brand-row");
        sidebar.getChildren().add(brand);
        ToggleButton accountItem = null;
        for (Screen screen : screens) {
            ToggleButton item = navItem(screen);
            navItems.put(screen.id(), item);
            if (screen.id().equals(ViewIds.ACCOUNT)) {
                accountItem = item;
            } else {
                sidebar.getChildren().add(item);
            }
        }
        Region spacer = new Region();
        VBox.setVgrow(spacer, Priority.ALWAYS);
        sidebar.getChildren().add(spacer);
        if (accountItem != null) {
            sidebar.getChildren().add(accountItem);
        }
        collapseButton.getStyleClass().add("ts-nav-collapse");
        collapseButton.setOnAction(e -> toggleSidebar());
        HBox collapseRow = new HBox(collapseButton);
        collapseRow.setAlignment(Pos.CENTER_LEFT);
        collapseRow.setStyle("-fx-padding: 4 0 0 4;");
        sidebar.getChildren().add(collapseRow);
        sidebar.setFillWidth(true);
    }

    private ToggleButton navItem(Screen screen) {
        ToggleButton item = new ToggleButton(screen.label(), Icons.of(screen.icon()));
        item.getStyleClass().setAll("ts-nav-item");
        item.setMnemonicParsing(false);
        item.setToggleGroup(navGroup);
        item.setMaxWidth(Double.MAX_VALUE);
        item.setAccessibleText(screen.label());
        item.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
            if (item.isSelected()) {
                e.consume();
            }
        });
        item.setOnAction(e -> {
            item.setSelected(true);
            show(screen.id());
        });
        int index = screens.indexOf(screen) + 1;
        Tips.install(item, index <= 10 ? screen.label() + "  (Ctrl+" + index % 10 + ")" : screen.label());
        return item;
    }

    private Node buildTopBar() {
        title.getStyleClass().add("ts-title");
        title.setMinWidth(0);
        avatar.getStyleClass().add("ts-avatar");
        account.getStyleClass().addAll("ts-btn-ghost", "ts-account-button");
        account.setGraphic(avatar);
        account.setMnemonicParsing(false);
        MenuItem settings = new MenuItem("Account & Settings", Icons.of(Icon.SETTINGS));
        settings.setOnAction(e -> show(ViewIds.ACCOUNT));
        MenuItem signOut = new MenuItem("Sign out", Icons.of(Icon.LOG_OUT));
        signOut.setOnAction(e -> signOut());
        account.getItems().setAll(settings, new SeparatorMenuItem(), signOut);
        HBox bar = new HBox(title, Toolbars.spacer(), account);
        bar.getStyleClass().add("ts-topbar");
        return bar;
    }

    private void showAccount(UserAccount user) {
        String name = user.displayName() == null || user.displayName().isBlank() ? user.username() : user.displayName();
        account.setText(name);
        avatar.setText(initials(name));
        account.setAccessibleText("Account: " + name);
    }

    static String initials(String name) {
        String[] words = name.trim().split("\\s+");
        StringBuilder out = new StringBuilder();
        for (String word : words) {
            if (!word.isEmpty() && out.length() < 2) {
                out.appendCodePoint(word.codePointAt(0));
            }
        }
        if (out.length() == 1 && words[0].length() > 1) {
            out.appendCodePoint(words[0].codePointAt(1));
        }
        return out.toString().toUpperCase(Locale.ROOT);
    }

    private void signOut() {
        work.run(() -> app.accounts().signOut(), null);
    }

    private void applyCollapse(boolean instant) {
        double width = root.getWidth();
        boolean auto = width > 0 && width < AUTO_COLLAPSE_BELOW;
        boolean want = userCollapsed != null ? userCollapsed : auto;
        if (want == collapsed && !instant) {
            return;
        }
        collapsed = want;
        sidebar.getStyleClass().remove("ts-collapsed");
        if (want) {
            sidebar.getStyleClass().add("ts-collapsed");
        }
        brandName.setVisible(!want);
        brandName.setManaged(!want);
        for (ToggleButton item : navItems.values()) {
            item.setContentDisplay(want ? ContentDisplay.GRAPHIC_ONLY : ContentDisplay.LEFT);
        }
        collapseButton.setGraphic(Icons.of(want ? Icon.CHEVRONS_RIGHT : Icon.CHEVRONS_LEFT));
        String label = want ? "Expand sidebar" : "Collapse sidebar";
        collapseButton.setAccessibleText(label);
        Tips.install(collapseButton, label + "  (Ctrl+B)");
        double from = sidebar.getPrefWidth();
        double to = want ? SIDEBAR_COLLAPSED_WIDTH : SIDEBAR_WIDTH;
        if (sidebarMotion != null) {
            sidebarMotion.stop();
        }
        if (instant) {
            setSidebarWidth(to);
        } else {
            sidebarMotion = Motion.tween(Motion.Tier.MEDIUM, want, f -> setSidebarWidth(from + (to - from) * f));
        }
    }

    private void setSidebarWidth(double width) {
        sidebar.setMinWidth(width);
        sidebar.setPrefWidth(width);
        sidebar.setMaxWidth(width);
    }

    private void swapContent(Node next) {
        List<Node> old = List.copyOf(content.getChildren());
        if (old.size() == 1 && old.getFirst() == next) {
            return;
        }
        content.getChildren().remove(next);
        content.getChildren().add(next);
        next.setOpacity(0);
        for (Node node : old) {
            node.setMouseTransparent(true);
        }
        Runnable cleanup = () -> {
            next.setOpacity(1);
            content.getChildren().removeIf(node -> node != next);
            old.forEach(node -> node.setMouseTransparent(false));
        };
        Animation fade = Motion.fadeIn(next, Motion.Tier.SCREEN);
        if (fade.getStatus() == Animation.Status.RUNNING) {
            var end = fade.getOnFinished();
            fade.setOnFinished(e -> {
                if (end != null) {
                    end.handle(e);
                }
                cleanup.run();
            });
        } else {
            cleanup.run();
        }
    }

    private void deliver(Slot slot, NavRequest request) {
        if (slot.failed() || slot.view == null) {
            return;
        }
        try {
            slot.view.accept(request);
        } catch (RuntimeException e) {
            slot.report("accepting " + request, e);
        }
    }

    private void shortcut(KeyEvent event) {
        if (dialogs.isOpen() || disposed) {
            return;
        }
        KeyCode code = event.getCode();
        boolean ctrl = event.isShortcutDown() && !event.isAltDown();
        if (ctrl && !event.isShiftDown()) {
            int digit = digit(code);
            if (digit == 0) {
                digit = 10;
            }
            if (digit >= 1 && digit <= screens.size()) {
                event.consume();
                show(screens.get(digit - 1).id());
                return;
            }
            switch (code) {
                case B -> {
                    event.consume();
                    toggleSidebar();
                }
                case ENTER -> {
                    if (command(Command.START_SCAN)) {
                        event.consume();
                    }
                }
                case E -> {
                    if (command(Command.TOGGLE_CAPTURE)) {
                        event.consume();
                    }
                }
                case SLASH, DIVIDE -> {
                    if (command(Command.FOCUS_DISPLAY_FILTER)) {
                        event.consume();
                    }
                }
                default -> {
                }
            }
        } else if (ctrl && code == KeyCode.P) {
            if (command(Command.TOGGLE_PANEL)) {
                event.consume();
            }
        } else if (code == KeyCode.ESCAPE && !event.isShortcutDown()) {
            Slot slot = current == null ? null : slots.get(current);
            if (slot != null && slot.view instanceof CommandTarget && command(Command.CLOSE)) {
                event.consume();
            }
        }
    }

    private static int digit(KeyCode code) {
        if (code.isDigitKey()) {
            String name = code.getName();
            char last = name.charAt(name.length() - 1);
            return Character.isDigit(last) ? last - '0' : -1;
        }
        return -1;
    }

    // Screens -----------------------------------------------------------------------------------

    /** One screen's life in this session. */
    private final class Slot {
        final Screen screen;
        View view;
        Node error;
        Instant shownAt;

        Slot(Screen screen) {
            this.screen = screen;
        }

        String title() {
            if (view != null && error == null) {
                try {
                    String t = view.title();
                    if (t != null && !t.isBlank()) {
                        return t;
                    }
                } catch (RuntimeException e) {
                    LOG.log(Level.WARNING, "title() of " + screen.id() + " failed", e);
                }
            }
            return screen.label();
        }

        boolean failed() {
            return error != null;
        }

        void ensureCreated() {
            if (view != null || error != null) {
                return;
            }
            try {
                view = Objects.requireNonNull(screen.create().apply(ui), "the constructor returned null");
                Objects.requireNonNull(view.node(), "node() returned null");
            } catch (RuntimeException | LinkageError e) {
                fail("opening", e);
            }
        }

        Node displayNode() {
            if (error != null) {
                return error;
            }
            try {
                return view.node();
            } catch (RuntimeException e) {
                fail("showing", e);
                return error;
            }
        }

        void shown(Instant at) {
            shownAt = at;
            app.events().publish(new ViewShown(screen.id(), at));
            if (error != null) {
                return;
            }
            try {
                view.onShown();
            } catch (RuntimeException | LinkageError e) {
                fail("showing", e);
                swapContent(error);
            }
        }

        void hide(Instant at) {
            if (shownAt != null) {
                Duration shownFor = Duration.between(shownAt, at);
                app.events().publish(new ViewHidden(screen.id(), at, shownFor.isNegative() ? Duration.ZERO : shownFor));
                shownAt = null;
            }
            if (view != null && error == null) {
                try {
                    view.onHidden();
                } catch (RuntimeException e) {
                    LOG.log(Level.ERROR, screen.label() + " failed while hiding", e);
                }
            }
        }

        void dispose() {
            if (view != null) {
                try {
                    view.dispose();
                } catch (RuntimeException e) {
                    LOG.log(Level.ERROR, screen.label() + " failed while closing", e);
                }
            }
            view = null;
            error = null;
        }

        /** A callback failed but the screen still stands: log and tell the user. */
        void report(String doing, RuntimeException e) {
            LOG.log(Level.ERROR, screen.label() + " failed while " + doing, e);
            Problem problem = Problem.of(e);
            toasts.error(screen.label() + " could not do that.", problem.advice());
        }

        private void fail(String doing, Throwable e) {
            LOG.log(Level.ERROR, screen.label() + " failed while " + doing, e);
            if (view != null) {
                try {
                    view.dispose();
                } catch (RuntimeException ignored) {
                    LOG.log(Level.DEBUG, "dispose after failure also failed", ignored);
                }
            }
            view = null;
            Problem cause = Problem.of(e);
            Problem shown = new Problem(screen.label() + " could not be opened.", Problem.UNEXPECTED_ADVICE,
                    cause.unexpected() ? cause.detail() : cause.message());
            EmptyState state = EmptyState.error(shown, this::retry);
            error = state;
        }

        private void retry() {
            error = null;
            view = null;
            if (screen.id().equals(current)) {
                ensureCreated();
                swapContent(displayNode());
                if (error == null) {
                    try {
                        view.onShown();
                    } catch (RuntimeException | LinkageError e) {
                        fail("showing", e);
                        swapContent(error);
                    }
                }
            }
        }
    }
}
