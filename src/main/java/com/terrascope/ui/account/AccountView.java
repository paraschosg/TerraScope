package com.terrascope.ui.account;

import com.terrascope.core.Events.AccountUpdated;
import com.terrascope.core.Events.RecordsChanged;
import com.terrascope.core.Events.SettingsChanged;
import com.terrascope.core.Fx;
import com.terrascope.core.Subscription;
import com.terrascope.model.account.Session;
import com.terrascope.model.account.UserAccount;
import com.terrascope.model.account.UserSettings;
import com.terrascope.service.AccountException;
import com.terrascope.service.AccountService;
import com.terrascope.ui.auth.PasswordInput;
import com.terrascope.ui.auth.StrengthMeter;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.DialogBox;
import com.terrascope.ui.kit.FormField;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Icons;
import com.terrascope.ui.kit.LoadingIndicator;
import com.terrascope.ui.kit.SegmentedControl;
import com.terrascope.ui.kit.Switch;
import com.terrascope.ui.kit.Toolbars;
import com.terrascope.ui.kit.UiWork;
import com.terrascope.ui.shell.NavRequest;
import com.terrascope.ui.shell.NavRequest.ShowSettings.Category;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.SpinnerValueFactory;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Window;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * Profile, privacy, recorded data and settings (DESIGN §F8): the categories on the left with
 * navigation selection, one form column (max 640, padding 32) on the right. Settings apply at once
 * and show an inline "Saved" for two seconds. Every account and settings call runs off the JavaFX
 * thread.
 */
public final class AccountView implements View {

    static final double CATEGORIES_WIDTH = 232;
    static final double FORM_MAX_WIDTH = 640;

    static final String PRIVACY_INTRO = "Your account remembers what the tools find, so the dashboard, the map and "
            + "your history can show it. It all stays on this computer. You can switch any part off, export "
            + "everything, or delete everything.";
    static final String PACKETS_NOTE = "Packet contents are never recorded. A capture is kept only when you save it "
            + "as a file, in the place you choose.";
    static final String RECORD_COMMANDS_TEXT = "Commands you type, including anything secret in them, will be "
            + "stored in your account on this computer.";

    private static final String STYLESHEET = Objects.requireNonNull(
            AccountView.class.getResource("account.css"), "account.css").toExternalForm();

    /** One recording switch of DESIGN §J. */
    enum Recording {
        SCANS("Scans", "Targets, devices found, open ports, services and findings."),
        DEVICES("Device inventory",
                "One entry per device seen: address, MAC, vendor, name, open ports, first and last seen."),
        CAPTURE_SUMMARIES("Capture summaries",
                "Counts, protocol mix, top talkers and duration of each capture. Never the packets themselves."),
        WIFI("Nearby Wi-Fi networks",
                "Names, signal and security of nearby Wi-Fi networks. Nothing is sent to them."),
        WEB_REVIEWS("Web reviews",
                "Web targets you reviewed, the findings, and redacted request/response evidence. "
                        + "Nothing leaves this computer."),
        USAGE("Tool usage", "Which tool you used, when, and for how long."),
        TERMINAL_COMMANDS("Terminal commands",
                "The text of commands you run. Off by default because commands can contain passwords.");

        final String title;
        final String text;

        Recording(String title, String text) {
            this.title = title;
            this.text = text;
        }

        boolean get(UserSettings s) {
            return switch (this) {
                case SCANS -> s.recordScans();
                case DEVICES -> s.recordDevices();
                case CAPTURE_SUMMARIES -> s.recordCaptureSummaries();
                case WIFI -> s.recordWifi();
                case WEB_REVIEWS -> s.recordWebScans();
                case USAGE -> s.recordUsage();
                case TERMINAL_COMMANDS -> s.recordTerminalCommands();
            };
        }

        UserSettings.Builder set(UserSettings.Builder b, boolean on) {
            return switch (this) {
                case SCANS -> b.recordScans(on);
                case DEVICES -> b.recordDevices(on);
                case CAPTURE_SUMMARIES -> b.recordCaptureSummaries(on);
                case WIFI -> b.recordWifi(on);
                case WEB_REVIEWS -> b.recordWebScans(on);
                case USAGE -> b.recordUsage(on);
                case TERMINAL_COMMANDS -> b.recordTerminalCommands(on);
            };
        }
    }

    private final UiContext ui;
    private final AccountService accounts;
    private final UiWork.Scope work;
    private final List<Subscription> subscriptions = new ArrayList<>();
    private final BorderPane root = new BorderPane();
    private final ListView<Category> categories = new ListView<>();
    private final StackPane formHost = new StackPane();
    private final ScrollPane formScroll = new ScrollPane();
    private final Map<Category, VBox> panes = new EnumMap<>(Category.class);
    private final Map<Category, SavedNote> savedNotes = new EnumMap<>(Category.class);

    // Profile
    private final Label usernameValue = new Label();
    private final TextField displayName = new TextField();
    private final FormField displayNameField = new FormField("Display name", displayName);
    private final Label memberSince = new Label();
    // Password
    private final PasswordInput currentPassword = new PasswordInput("Current password", false);
    private final PasswordInput newPassword = new PasswordInput("New password", false);
    private final PasswordInput confirmPassword = new PasswordInput("Confirm new password", false);
    private final StrengthMeter meter = new StrengthMeter();
    private final Button changePassword = Buttons.primary("Change password");
    // Privacy
    private final Map<Recording, Switch> switches = new EnumMap<>(Recording.class);
    // Your data
    private final VBox countsBox = new VBox();
    private final Label countsText = new Label();
    private final Button exportButton = Buttons.withIcon(Buttons.secondary("Export my data"), Icon.DOWNLOAD);
    private final Button deleteData = Buttons.danger("Delete my data…");
    private final Button deleteAccount = Buttons.danger("Delete my account…");
    // Engines
    private final TextField nmapPath = new TextField();
    private final FormField nmapField = new FormField("Nmap path", nmapPath);
    private final TextField shellPath = new TextField();
    private final FormField shellField = new FormField("Shell path", shellPath);
    private final Spinner<Integer> fontSize = new Spinner<>();
    // Capture
    private final TextField packetLimit = new TextField();
    private final FormField packetLimitField = new FormField("Stop a capture at", packetLimit);
    // Appearance
    private final SegmentedControl<Boolean> reducedMotion = new SegmentedControl<>(List.of(false, true),
            on -> on ? "On" : "Off", false);

    private AccountWords.Counts counts;
    private DeleteDialog deleteDialog;
    private boolean countsStale = true;
    private boolean syncing;
    private boolean shown;
    private boolean busyPassword;
    private boolean disposed;

    public AccountView(UiContext ui) {
        this.ui = Objects.requireNonNull(ui);
        this.accounts = ui.app().accounts();
        this.work = new UiWork.Scope(ui.toasts());

        categories.getItems().setAll(Category.values());
        categories.getStyleClass().add("ts-account-categories");
        categories.setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(Category item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : AccountWords.label(item));
            }
        });
        categories.setMinWidth(CATEGORIES_WIDTH);
        categories.setPrefWidth(CATEGORIES_WIDTH);
        categories.setMaxWidth(CATEGORIES_WIDTH);
        categories.setAccessibleText("Categories");
        categories.getSelectionModel().selectedItemProperty().addListener((obs, was, now) -> {
            if (now != null) {
                showCategory(now);
            }
        });

        formHost.setAlignment(Pos.TOP_LEFT);
        formHost.getStyleClass().add("ts-account-form-host");
        formScroll.setContent(formHost);
        formScroll.setFitToWidth(true);
        formScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        formScroll.getStyleClass().add("ts-account-scroll");

        root.setLeft(categories);
        root.setCenter(formScroll);
        root.getStyleClass().add("ts-account");
        root.getStylesheets().addAll(STYLESHEET, PasswordInput.stylesheet());

        buildPanes();
        categories.getSelectionModel().select(Category.PROFILE);
        syncSettings(ui.app().settings().current());
        ui.app().session().ifPresent(session -> syncProfile(session.user()));

        subscriptions.add(ui.app().events().subscribe(SettingsChanged.class, Fx.on(e -> {
            if (!disposed) {
                syncSettings(e.settings());
            }
        })));
        subscriptions.add(ui.app().events().subscribe(AccountUpdated.class, Fx.on(e -> {
            if (!disposed) {
                syncProfile(e.user());
            }
        })));
        subscriptions.add(ui.app().events().subscribe(RecordsChanged.class, Fx.on(e -> {
            if (disposed) {
                return;
            }
            countsStale = true;
            if (shown && selected() == Category.YOUR_DATA) {
                loadCounts(null);
            }
        })));
    }

    @Override
    public String id() {
        return ViewIds.ACCOUNT;
    }

    @Override
    public String title() {
        return "Account & Settings";
    }

    @Override
    public Node node() {
        return root;
    }

    @Override
    public void onShown() {
        shown = true;
        syncSettings(ui.app().settings().current());
        if (selected() == Category.YOUR_DATA && countsStale) {
            loadCounts(null);
        }
    }

    @Override
    public void onHidden() {
        shown = false;
        savedNotes.values().forEach(SavedNote::reset);
        clearPasswords();
    }

    @Override
    public void accept(NavRequest request) {
        if (request instanceof NavRequest.ShowSettings(Category category)) {
            select(category);
        }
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
        savedNotes.values().forEach(SavedNote::reset);
        clearPasswords();
    }

    /** Opens a category, as {@code ShowSettings} does. */
    public void select(Category category) {
        categories.getSelectionModel().select(category);
        categories.scrollTo(category);
    }

    Category selected() {
        return categories.getSelectionModel().getSelectedItem();
    }

    private void showCategory(Category category) {
        formHost.getChildren().setAll(panes.get(category));
        formScroll.setVvalue(0);
        if (category == Category.YOUR_DATA && (countsStale || counts == null)) {
            loadCounts(null);
        }
    }

    // Panes -------------------------------------------------------------------------------------

    private void buildPanes() {
        panes.put(Category.PROFILE, pane(Category.PROFILE, profileContent()));
        panes.put(Category.PASSWORD, pane(Category.PASSWORD, passwordContent()));
        panes.put(Category.PRIVACY, pane(Category.PRIVACY, privacyContent()));
        panes.put(Category.YOUR_DATA, pane(Category.YOUR_DATA, dataContent()));
        panes.put(Category.ENGINES, pane(Category.ENGINES, enginesContent()));
        panes.put(Category.CAPTURE, pane(Category.CAPTURE, captureContent()));
        panes.put(Category.APPEARANCE, pane(Category.APPEARANCE, appearanceContent()));
        panes.put(Category.ABOUT, pane(Category.ABOUT, aboutContent()));
    }

    private VBox pane(Category category, List<Node> content) {
        Label title = new Label(AccountWords.label(category));
        title.getStyleClass().add("ts-title");
        SavedNote saved = new SavedNote();
        savedNotes.put(category, saved);
        HBox header = new HBox(12, title, Toolbars.spacer(), saved);
        header.setAlignment(Pos.CENTER_LEFT);
        VBox pane = new VBox(header);
        pane.getChildren().addAll(content);
        pane.getStyleClass().addAll("ts-form", "ts-account-pane");
        pane.setMaxWidth(FORM_MAX_WIDTH);
        pane.setFillWidth(true);
        return pane;
    }

    private List<Node> profileContent() {
        usernameValue.getStyleClass().add("ts-body");
        VBox username = labelled("User name", usernameValue);
        displayNameField.setHelp("What TerraScope shows at the top right. Leave it blank to use your user name.");
        displayName.setOnAction(e -> saveDisplayName());
        displayName.focusedProperty().addListener((obs, was, now) -> {
            if (!now) {
                saveDisplayName();
            }
        });
        displayName.textProperty().addListener((obs, was, now) -> displayNameField.clearState());
        memberSince.getStyleClass().add("ts-caption");
        memberSince.setWrapText(true);
        memberSince.setMinHeight(Region.USE_PREF_SIZE);
        Button signOut = Buttons.withIcon(Buttons.secondary("Sign out"), Icon.LOG_OUT);
        signOut.setOnAction(e -> {
            signOut.setDisable(true);
            work.run(() -> {
                accounts.signOut();
                return Boolean.TRUE;
            }, done -> { }, problem -> {
                signOut.setDisable(false);
                UiWork.toast(ui.toasts(), problem);
            });
        });
        return List.of(username, displayNameField, memberSince, Toolbars.rule(), new HBox(signOut));
    }

    private List<Node> passwordContent() {
        Label intro = paragraph("Choose a password of at least 10 characters that you do not use anywhere else.");
        newPassword.control().textProperty().addListener((obs, was, now) -> {
            newPassword.field().clearState();
            char[] candidate = newPassword.read();
            try {
                meter.update(accounts, candidate);
            } finally {
                Arrays.fill(candidate, '\0');
            }
        });
        currentPassword.control().textProperty().addListener((obs, was, now) -> currentPassword.field().clearState());
        confirmPassword.control().textProperty().addListener((obs, was, now) -> confirmPassword.field().clearState());
        changePassword.setOnAction(e -> changePassword());
        for (PasswordInput input : List.of(currentPassword, newPassword, confirmPassword)) {
            input.control().setOnKeyPressed(e -> {
                if (e.getCode() == KeyCode.ENTER) {
                    e.consume();
                    changePassword();
                }
            });
        }
        VBox newBox = new VBox(8, newPassword.field(), meter);
        return List.of(intro, currentPassword.field(), newBox, confirmPassword.field(), new HBox(changePassword));
    }

    private List<Node> privacyContent() {
        List<Node> nodes = new ArrayList<>();
        nodes.add(paragraph(PRIVACY_INTRO));
        VBox rows = new VBox();
        rows.getStyleClass().add("ts-account-switches");
        for (Recording recording : Recording.values()) {
            Switch toggle = new Switch(false);
            toggle.setAccessibleText(recording.title);
            switches.put(recording, toggle);
            Label title = new Label(recording.title);
            title.getStyleClass().add("ts-body-strong");
            title.setLabelFor(toggle);
            HBox line = new HBox(12, title, Toolbars.spacer(), toggle);
            line.setAlignment(Pos.CENTER_LEFT);
            Label text = new Label(recording.text);
            text.getStyleClass().add("ts-caption");
            text.setWrapText(true);
            text.setMinHeight(Region.USE_PREF_SIZE);
            toggle.setAccessibleHelp(recording.text);
            VBox row = new VBox(2, line, text);
            row.getStyleClass().add("ts-account-switch-row");
            rows.getChildren().add(row);
            toggle.selectedProperty().addListener((obs, was, now) -> switched(recording, toggle, now));
        }
        nodes.add(rows);
        Label note = new Label(PACKETS_NOTE, Icons.of(Icon.LOCK));
        note.getStyleClass().addAll("ts-body", "ts-account-note");
        note.setWrapText(true);
        note.setMinHeight(Region.USE_PREF_SIZE);
        nodes.add(note);
        return nodes;
    }

    private List<Node> dataContent() {
        countsText.getStyleClass().add("ts-body");
        countsText.setWrapText(true);
        countsText.setMinHeight(Region.USE_PREF_SIZE);
        countsBox.getChildren().setAll(new LoadingIndicator("Counting what is recorded"));
        exportButton.setOnAction(e -> exportData());
        deleteData.setOnAction(e -> loadCounts(this::confirmDeleteData));
        deleteAccount.setOnAction(e -> loadCounts(this::confirmDeleteAccount));
        VBox export = section("Export my data",
                "Writes everything recorded for your account to one JSON file in a folder you choose.", exportButton);
        VBox wipe = section("Delete my data",
                "Removes scans, devices, capture summaries, Wi-Fi surveys and activity. Your account and its "
                        + "settings stay.",
                deleteData);
        VBox remove = section("Delete my account",
                "Removes your account and everything recorded for it, then signs you out.", deleteAccount);
        return List.of(countsBox, Toolbars.rule(), export, Toolbars.rule(), wipe, remove);
    }

    private List<Node> enginesContent() {
        nmapPath.getStyleClass().add("ts-mono");
        nmapPath.setPromptText("Found automatically");
        nmapField.setHelp("The nmap.exe used by the Nmap engine. Leave it blank to find it automatically.");
        shellPath.getStyleClass().add("ts-mono");
        shellPath.setPromptText("Windows PowerShell");
        shellField.setHelp("The shell the terminal starts. Leave it blank to use Windows PowerShell.");
        wirePath(nmapPath, nmapField, "nmap.exe", (b, v) -> b.nmapPath(v), UserSettings::nmapPath);
        wirePath(shellPath, shellField, "the shell", (b, v) -> b.terminalShell(v), UserSettings::terminalShell);
        fontSize.setValueFactory(new SpinnerValueFactory.IntegerSpinnerValueFactory(9, 24, 13));
        fontSize.setEditable(true);
        fontSize.setPrefWidth(120);
        fontSize.valueProperty().addListener((obs, was, now) -> {
            if (now != null) {
                apply(Category.ENGINES, b -> b.terminalFontSize(now));
            }
        });
        FormField fontField = new FormField("Terminal font size", fontSize);
        fontSize.setMaxWidth(120);
        fontField.setHelp("In points, 9 to 24. Applies to terminals opened from now on.");
        Button browseNmap = browse(nmapPath, "Choose nmap.exe", true);
        Button browseShell = browse(shellPath, "Choose the shell", true);
        return List.of(withButton(nmapField, browseNmap), withButton(shellField, browseShell), fontField);
    }

    private List<Node> captureContent() {
        packetLimit.getStyleClass().add("ts-mono");
        packetLimit.setMaxWidth(200);
        packetLimitField.setHelp("A live capture stops by itself at this many packets, to keep memory in check. "
                + "Default " + Formats.count(UserSettings.DEFAULT_MAX_PACKETS) + ".");
        packetLimit.setOnAction(e -> savePacketLimit());
        packetLimit.focusedProperty().addListener((obs, was, now) -> {
            if (!now) {
                savePacketLimit();
            }
        });
        packetLimit.textProperty().addListener((obs, was, now) -> {
            if (!syncing) {
                packetLimitField.clearState();
            }
        });
        Label unit = new Label("packets");
        unit.getStyleClass().add("ts-body");
        // Replace the field by a line holding it and its unit (set first, then move the field in).
        HBox line = new HBox(8);
        line.setAlignment(Pos.CENTER_LEFT);
        packetLimitField.getChildren().set(packetLimitField.getChildren().indexOf(packetLimit), line);
        line.getChildren().addAll(packetLimit, unit);
        return List.of(packetLimitField);
    }

    private List<Node> appearanceContent() {
        reducedMotion.setAccessibleText("Reduce motion");
        reducedMotion.valueProperty().addListener((obs, was, now) -> {
            if (now != null) {
                apply(Category.APPEARANCE, b -> b.reducedMotion(now));
            }
        });
        Label help = new Label("Holds the 3D views still and makes animations instant. "
                + "TerraScope also follows the Windows setting.");
        help.getStyleClass().add("ts-caption");
        help.setWrapText(true);
        help.setMinHeight(Region.USE_PREF_SIZE);
        Label label = new Label("REDUCE MOTION");
        label.getStyleClass().add("ts-label");
        label.setLabelFor(reducedMotion);
        return List.of(new VBox(4, label, new HBox(reducedMotion), help));
    }

    private List<Node> aboutContent() {
        String version = AccountView.class.getPackage().getImplementationVersion();
        Label name = new Label("TerraScope " + (version == null ? "0.1.0" : version));
        name.getStyleClass().add("ts-section");
        Label what = paragraph("A network scanner and packet analyser with a terminal, for networks you own or "
                + "are authorised to test. Everything stays on this computer.");
        List<Node> nodes = new ArrayList<>(List.of(name, what));
        Label home = new Label(ui.app().paths().home().toString());
        home.getStyleClass().add("ts-mono");
        home.setWrapText(true);
        nodes.add(labelled("Data folder", home));
        Label runtime = new Label("Java " + System.getProperty("java.version", "?") + ", JavaFX "
                + System.getProperty("javafx.version", "?"));
        runtime.getStyleClass().add("ts-body");
        nodes.add(labelled("Runtime", runtime));
        if (ui.app().demo()) {
            nodes.add(paragraph("Running on sample data. Nothing you do here touches a real network."));
        }
        return nodes;
    }

    // Profile -----------------------------------------------------------------------------------

    private void syncProfile(UserAccount user) {
        usernameValue.setText(user.username());
        if (!displayName.isFocused()) {
            displayName.setText(user.displayName());
        }
        ZoneId zone = ui.clock().getZone();
        String since = "Account created " + Formats.date(user.createdAt(), zone) + " on this computer.";
        if (user.lastSignInAt() != null) {
            since += " Signed in " + Formats.dateTime(user.lastSignInAt(), zone) + ".";
        }
        memberSince.setText(since);
    }

    private void saveDisplayName() {
        String wanted = displayName.getText().strip();
        String current = ui.app().session().map(Session::user).map(UserAccount::displayName).orElse("");
        String username = ui.app().session().map(Session::user).map(UserAccount::username).orElse("");
        if (wanted.equals(current) || (wanted.isEmpty() && current.equals(username))) {
            return;
        }
        work.run(() -> accounts.updateDisplayName(wanted), user -> {
            syncProfile(user);
            saved(Category.PROFILE);
        }, problem -> displayNameField.showError(problem.message() + " " + problem.advice()));
    }

    // Password ----------------------------------------------------------------------------------

    private void changePassword() {
        if (busyPassword) {
            return;
        }
        currentPassword.field().clearState();
        newPassword.field().clearState();
        confirmPassword.field().clearState();
        boolean ok = true;
        if (currentPassword.isEmpty()) {
            currentPassword.field().showError("Enter the password you sign in with.");
            ok = false;
        }
        char[] next = newPassword.read();
        char[] again = confirmPassword.read();
        try {
            if (next.length == 0) {
                newPassword.field().showError("Choose a new password.");
                ok = false;
            } else {
                List<String> problems = accounts.passwordProblems(next);
                if (!problems.isEmpty()) {
                    newPassword.field().showError(problems.getFirst());
                    ok = false;
                } else if (!Arrays.equals(next, again)) {
                    confirmPassword.field().showError("The passwords do not match. Type the same password twice.");
                    ok = false;
                }
            }
        } finally {
            Arrays.fill(again, '\0');
            if (!ok) {
                Arrays.fill(next, '\0');
            }
        }
        if (!ok) {
            return;
        }
        char[] current = currentPassword.read();
        setPasswordBusy(true);
        work.run(() -> {
            try {
                accounts.changePassword(current, next);
                return (AccountException) null;
            } catch (AccountException failure) {
                return failure;
            } finally {
                Arrays.fill(current, '\0');
                Arrays.fill(next, '\0');
            }
        }, failure -> {
            setPasswordBusy(false);
            if (failure == null) {
                clearPasswords();
                saved(Category.PASSWORD);
                ui.toasts().success("Your password was changed.");
            } else if (failure.kind() == AccountException.Kind.WRONG_CREDENTIALS) {
                currentPassword.clear();
                currentPassword.field().showError(words(failure));
                currentPassword.requestFocus();
            } else if (failure.kind() == AccountException.Kind.WEAK_PASSWORD) {
                newPassword.field().showError(words(failure));
            } else {
                ui.toasts().error(failure);
            }
        }, problem -> {
            setPasswordBusy(false);
            UiWork.toast(ui.toasts(), problem);
        });
    }

    private void setPasswordBusy(boolean busy) {
        busyPassword = busy;
        changePassword.setDisable(busy);
        changePassword.setText(busy ? "Changing password…" : "Change password");
        currentPassword.setDisable(busy);
        newPassword.setDisable(busy);
        confirmPassword.setDisable(busy);
    }

    private void clearPasswords() {
        currentPassword.clear();
        newPassword.clear();
        confirmPassword.clear();
        meter.update(null, List.of());
    }

    // Privacy -----------------------------------------------------------------------------------

    private void switched(Recording recording, Switch toggle, boolean on) {
        if (syncing) {
            return;
        }
        if (recording == Recording.TERMINAL_COMMANDS && on) {
            DialogBox box = new DialogBox("Record terminal commands?").text(RECORD_COMMANDS_TEXT);
            boolean[] confirmed = {false};
            box.cancel("Cancel");
            box.confirm("Record commands", () -> {
                confirmed[0] = true;
                apply(Category.PRIVACY, b -> recording.set(b, true));
            });
            box.setOnClosed(() -> {
                if (!confirmed[0]) {
                    setQuietly(toggle, false);
                }
            });
            box.show(ui.dialogs(), true);
            return;
        }
        apply(Category.PRIVACY, b -> recording.set(b, on));
    }

    // Your data ---------------------------------------------------------------------------------

    private void loadCounts(Consumer<AccountWords.Counts> then) {
        var history = ui.app().history();
        var inventory = ui.app().inventory();
        if (counts == null) {
            countsBox.getChildren().setAll(new LoadingIndicator("Counting what is recorded"));
        }
        work.run(() -> new AccountWords.Counts(
                history.countScans(),
                inventory.countDevices(),
                history.countCaptures(),
                history.countWifiSurveys()), loaded -> {
            counts = loaded;
            countsStale = false;
            countsText.setText("Recorded for your account: " + AccountWords.recorded(loaded) + ".");
            countsBox.getChildren().setAll(countsText);
            if (then != null) {
                then.accept(loaded);
            }
        }, problem -> {
            countsBox.getChildren().setAll(paragraph(problem.message() + " " + problem.advice()));
            UiWork.toast(ui.toasts(), problem);
        });
    }

    private void exportData() {
        Window window = root.getScene() == null ? null : root.getScene().getWindow();
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle("Export my data to");
        File documents = new File(System.getProperty("user.home"), "Documents");
        if (documents.isDirectory()) {
            chooser.setInitialDirectory(documents);
        }
        File folder = chooser.showDialog(window);
        if (folder == null) {
            return;
        }
        exportTo(folder.toPath());
    }

    /** Exports into {@code folder} off the JavaFX thread and says where the file went. */
    void exportTo(Path folder) {
        exportButton.setDisable(true);
        exportButton.setText("Exporting…");
        work.run(() -> accounts.exportData(folder), file -> {
            exportButton.setDisable(false);
            exportButton.setText("Export my data");
            ui.toasts().success("Exported your data to " + file + ".");
        }, problem -> {
            exportButton.setDisable(false);
            exportButton.setText("Export my data");
            UiWork.toast(ui.toasts(), problem);
        });
    }

    private void confirmDeleteData(AccountWords.Counts known) {
        deleteDialog = new DeleteDialog(ui, work, "Delete my data?", AccountWords.deleteDataText(known), "Delete my data",
                accounts::deleteRecordedData,
                () -> ui.toasts().success("Your recorded data was deleted."));
        deleteDialog.show();
    }

    private void confirmDeleteAccount(AccountWords.Counts known) {
        String username = ui.app().session().map(s -> s.user().username()).orElse("");
        deleteDialog = new DeleteDialog(ui, work, "Delete my account?", AccountWords.deleteAccountText(username, known),
                "Delete my account", accounts::deleteAccount, () -> { });
        deleteDialog.show();
    }

    // Engines and capture -----------------------------------------------------------------------

    private interface PathSetter {
        UserSettings.Builder set(UserSettings.Builder builder, String value);
    }

    private void wirePath(TextField field, FormField form, String what, PathSetter setter,
                          java.util.function.Function<UserSettings, String> getter) {
        Runnable save = () -> {
            String value = field.getText().strip();
            if (value.equals(getter.apply(ui.app().settings().current()))) {
                return;
            }
            work.run(() -> value.isEmpty() || Files.isRegularFile(Path.of(value)), exists -> {
                if (!exists) {
                    form.showError("There is no file at this path. Check it, or leave the field blank to use " + (
                            what.equals("nmap.exe") ? "the nmap.exe found automatically." : "Windows PowerShell."));
                } else {
                    apply(Category.ENGINES, b -> setter.set(b, value));
                }
            }, problem -> form.showError("This is not a path. Check it, or leave the field blank."));
        };
        field.setOnAction(e -> save.run());
        field.focusedProperty().addListener((obs, was, now) -> {
            if (!now) {
                save.run();
            }
        });
        field.textProperty().addListener((obs, was, now) -> {
            if (!syncing) {
                form.clearState();
            }
        });
    }

    private Button browse(TextField target, String title, boolean executable) {
        Button button = Buttons.secondary("Browse…");
        button.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle(title);
            if (executable) {
                chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Programs", "*.exe"));
            }
            String now = target.getText().strip();
            if (!now.isEmpty()) {
                File parent = new File(now).getParentFile();
                if (parent != null && parent.isDirectory()) {
                    chooser.setInitialDirectory(parent);
                }
            }
            Window window = root.getScene() == null ? null : root.getScene().getWindow();
            File chosen = chooser.showOpenDialog(window);
            if (chosen != null) {
                target.setText(chosen.getAbsolutePath());
                target.fireEvent(new javafx.event.ActionEvent());
            }
        });
        return button;
    }

    private void savePacketLimit() {
        if (syncing) {
            return;
        }
        OptionalInt value = AccountWords.packetLimit(packetLimit.getText());
        if (value.isEmpty()) {
            packetLimitField.showError(AccountWords.packetLimitProblem());
            return;
        }
        int limit = value.getAsInt();
        setQuietly(packetLimit, Formats.count(limit));
        apply(Category.CAPTURE, b -> b.maxPacketsPerCapture(limit));
    }

    // Settings ----------------------------------------------------------------------------------

    /** Stores the changed settings off the JavaFX thread; "Saved" on success, the old values back on failure. */
    void apply(Category where, UnaryOperator<UserSettings.Builder> change) {
        if (syncing || disposed) {
            return;
        }
        var service = ui.app().settings();
        UserSettings before = service.current();
        UserSettings next = change.apply(before.toBuilder()).build();
        if (next.equals(before)) {
            return;
        }
        work.run(() -> {
            service.update(next);
            return next;
        }, stored -> {
            syncSettings(stored);
            saved(where);
        }, problem -> {
            UiWork.toast(ui.toasts(), problem);
            syncSettings(service.current());
        });
    }

    private void saved(Category where) {
        SavedNote note = savedNotes.get(where);
        if (note != null) {
            note.flash();
        }
    }

    /** Shows {@code settings} in the controls without storing anything. */
    void syncSettings(UserSettings settings) {
        syncing = true;
        try {
            for (Recording recording : Recording.values()) {
                Switch toggle = switches.get(recording);
                if (toggle.isSelected() != recording.get(settings)) {
                    toggle.setSelected(recording.get(settings));
                }
            }
            if (!nmapPath.isFocused()) {
                nmapPath.setText(settings.nmapPath());
            }
            if (!shellPath.isFocused()) {
                shellPath.setText(settings.terminalShell());
            }
            if (!Objects.equals(fontSize.getValue(), settings.terminalFontSize())) {
                fontSize.getValueFactory().setValue(settings.terminalFontSize());
            }
            if (!packetLimit.isFocused()) {
                packetLimit.setText(Formats.count(settings.maxPacketsPerCapture()));
            }
            reducedMotion.setValue(settings.reducedMotion());
        } finally {
            syncing = false;
        }
    }

    private void setQuietly(Switch toggle, boolean on) {
        syncing = true;
        try {
            toggle.setSelected(on);
        } finally {
            syncing = false;
        }
    }

    private void setQuietly(TextField field, String text) {
        syncing = true;
        try {
            field.setText(text);
        } finally {
            syncing = false;
        }
    }

    // Building blocks ---------------------------------------------------------------------------

    private static Label paragraph(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("ts-body");
        label.setWrapText(true);
        label.setMinHeight(Region.USE_PREF_SIZE);
        return label;
    }

    private static VBox labelled(String label, Node value) {
        Label head = new Label(label.toUpperCase(java.util.Locale.ROOT));
        head.getStyleClass().add("ts-label");
        return new VBox(4, head, value);
    }

    private static VBox section(String title, String text, Button action) {
        Label head = new Label(title);
        head.getStyleClass().add("ts-section");
        VBox box = new VBox(8, head, paragraph(text), new HBox(action));
        box.getStyleClass().add("ts-account-section");
        return box;
    }

    private static HBox withButton(FormField field, Button button) {
        HBox.setHgrow(field, Priority.ALWAYS);
        HBox line = new HBox(8, field, button);
        line.setAlignment(Pos.TOP_LEFT);
        // Align the button with the field, below the label.
        button.translateYProperty().bind(field.control().layoutYProperty());
        return line;
    }

    static String words(AccountException failure) {
        return failure.advice().isBlank() ? failure.getMessage() : failure.getMessage() + " " + failure.advice();
    }

    // For tests ---------------------------------------------------------------------------------

    Switch switchOf(Recording recording) {
        return switches.get(recording);
    }

    SavedNote savedNote(Category category) {
        return savedNotes.get(category);
    }

    DeleteDialog deleteDialog() {
        return deleteDialog;
    }

    AccountWords.Counts counts() {
        return counts;
    }

    TextField packetLimitControl() {
        return packetLimit;
    }

    FormField packetLimitField() {
        return packetLimitField;
    }

    PasswordInput currentPasswordInput() {
        return currentPassword;
    }

    PasswordInput newPasswordInput() {
        return newPassword;
    }

    PasswordInput confirmPasswordInput() {
        return confirmPassword;
    }

    Button changePasswordButton() {
        return changePassword;
    }

    Button deleteDataButton() {
        return deleteData;
    }

    Button deleteAccountButton() {
        return deleteAccount;
    }

    TextField displayNameControl() {
        return displayName;
    }

    SegmentedControl<Boolean> reducedMotionControl() {
        return reducedMotion;
    }

    void submitPasswordChange() {
        changePassword();
    }
}
