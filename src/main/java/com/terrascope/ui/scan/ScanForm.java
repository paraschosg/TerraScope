package com.terrascope.ui.scan;

import com.terrascope.model.Availability;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.service.InvalidSpecException;
import com.terrascope.ui.kit.Banner;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.FormField;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Icons;
import com.terrascope.ui.kit.SegmentedControl;
import com.terrascope.ui.kit.Switch;
import com.terrascope.ui.kit.Tips;
import com.terrascope.ui.kit.Tone;
import javafx.animation.PauseTransition;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * The top of the scanner (DESIGN §F3): TARGET and PORTS, PROFILE, ENGINE with its availability,
 * the Custom options, Start scan, and under them the honest plan sentence with the plan's
 * warnings. It builds {@link ScanRequest}s and shows what the screen tells it; it calls no
 * service. {@link #setOnChange} fires 300 ms after the last edit. Use on the JavaFX thread.
 */
final class ScanForm {

    static final Duration DEBOUNCE = Duration.millis(300);

    private final VBox root = new VBox();
    private final TextField target = new TextField();
    private final TextField ports = new TextField();
    private final FormField targetField;
    private final FormField portsField;
    private final StackPane profileSlot = new StackPane();
    private SegmentedControl<ScanProfile> profile;
    private final SegmentedControl<ScanEngineKind> engine;
    private final Label engineNote = new Label();
    private final Hyperlink engineSettings = new Hyperlink("Open settings");
    private final Button start = Buttons.primary("Start scan");
    private final Switch discover = new Switch(true);
    private final Switch scanPorts = new Switch(true);
    private final Switch services = new Switch(true);
    private final Switch os = new Switch(false);
    private final SegmentedControl<ScanTiming> timing;
    private final TextField nmapArgs = new TextField();
    private final FormField nmapArgsField;
    private final VBox custom = new VBox();
    private final Label plan = new Label();
    private final Label commandLine = new Label();
    private final Banner planWarnings = new Banner(Tone.WARNING, "");
    private final PauseTransition debounce = new PauseTransition(DEBOUNCE);
    private Availability nmapAvailability;
    private Runnable onChange = () -> { };
    private Runnable onOpenSettings = () -> { };
    private boolean running;
    private boolean quiet;

    ScanForm(List<ScanProfile> profiles, ScanTiming defaultTiming) {
        root.getStyleClass().add("ts-scan-form");

        target.getStyleClass().add("ts-mono");
        target.setPromptText("192.168.1.0/24");
        target.setAccessibleText("Target");
        targetField = new FormField("Target", target);
        HBox.setHgrow(targetField, Priority.ALWAYS);
        targetField.setMinWidth(220);

        ports.getStyleClass().add("ts-mono");
        ports.setAccessibleText("Ports");
        portsField = new FormField("Ports", ports);
        portsField.setPrefWidth(220);
        portsField.setMinWidth(180);
        portsField.setMaxWidth(260);

        HBox first = new HBox(16, targetField, portsField);
        first.getStyleClass().add("ts-scan-form-row");

        setProfiles(profiles);
        engine = new SegmentedControl<>(List.of(ScanEngineKind.values()), ScanEngineKind::label, ScanEngineKind.BUILT_IN);
        engine.setAccessibleText("Engine");
        engineNote.getStyleClass().addAll("ts-caption", "ts-engine-note");
        engineNote.setMinWidth(0);
        engineSettings.setOnAction(e -> onOpenSettings.run());
        engineSettings.setManaged(false);
        engineSettings.setVisible(false);
        HBox engineRow = new HBox(8, engine, engineNote, engineSettings);
        engineRow.setAlignment(Pos.CENTER_LEFT);
        engineRow.setMinWidth(0);

        Buttons.withIcon(start, Icon.PLAY);
        start.setAccessibleText("Start scan");
        Tips.install(start, "Start scan  (Ctrl+Enter)");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        spacer.setMinWidth(8);
        VBox profileBox = labelled("Profile", profileSlot);
        VBox engineBox = labelled("Engine", engineRow);
        engineBox.setMinWidth(0);
        HBox.setHgrow(engineBox, Priority.SOMETIMES);
        HBox second = new HBox(24, profileBox, engineBox, spacer, start);
        second.setAlignment(Pos.BOTTOM_LEFT);
        second.getStyleClass().add("ts-scan-form-row");

        timing = new SegmentedControl<>(List.of(ScanTiming.values()), ScanTiming::label,
                defaultTiming == null ? ScanTiming.POLITE : defaultTiming);
        timing.setAccessibleText("Timing");
        nmapArgs.getStyleClass().add("ts-mono");
        nmapArgs.setPromptText("-sV --reason");
        nmapArgsField = new FormField("Extra nmap options", nmapArgs);
        nmapArgsField.setPrefWidth(320);
        nmapArgsField.setMaxWidth(420);
        FlowPane switches = new FlowPane(24, 12,
                switchBox("Find devices first", discover),
                switchBox("Scan ports", scanPorts),
                switchBox("Identify services", services),
                switchBox("Guess the OS", os),
                labelled("Timing", timing),
                nmapArgsField);
        switches.setAlignment(Pos.BOTTOM_LEFT);
        custom.getChildren().add(switches);
        custom.getStyleClass().add("ts-scan-custom");
        show(custom, false);

        plan.getStyleClass().addAll("ts-body", "ts-plan-sentence");
        plan.setWrapText(true);
        plan.setMinHeight(Region.USE_PREF_SIZE);
        plan.setMinWidth(0);
        commandLine.getStyleClass().addAll("ts-mono", "ts-secondary", "ts-command-line");
        commandLine.setMinWidth(0);
        commandLine.setTextOverrun(javafx.scene.control.OverrunStyle.CENTER_ELLIPSIS);
        show(commandLine, false);
        show(planWarnings, false);

        root.getChildren().addAll(first, second, custom, plan, commandLine, planWarnings);

        debounce.setOnFinished(e -> onChange.run());
        target.textProperty().addListener((o, a, b) -> edited());
        ports.textProperty().addListener((o, a, b) -> edited());
        nmapArgs.textProperty().addListener((o, a, b) -> edited());
        engine.valueProperty().addListener((o, a, b) -> {
            updateEngineNote();
            updateCustom();
            edited();
        });
        timing.valueProperty().addListener((o, a, b) -> edited());
        scanPorts.selectedProperty().addListener((o, a, b) -> {
            updatePortsEnabled();
            edited();
        });
        for (Switch s : List.of(discover, services, os)) {
            s.selectedProperty().addListener((o, a, b) -> edited());
        }
        updateEngineNote();
        applyProfile(this.profile.getValue());
    }

    Node node() {
        return root;
    }

    Button startButton() {
        return start;
    }

    TextField target() {
        return target;
    }

    TextField ports() {
        return ports;
    }

    TextField nmapArgs() {
        return nmapArgs;
    }

    SegmentedControl<ScanProfile> profile() {
        return profile;
    }

    SegmentedControl<ScanEngineKind> engine() {
        return engine;
    }

    void setOnChange(Runnable action) {
        onChange = action == null ? () -> { } : action;
    }

    void setOnOpenSettings(Runnable action) {
        onOpenSettings = action == null ? () -> { } : action;
    }

    /** Replaces the profile segments (keeps the selected id when it still exists). */
    void setProfiles(List<ScanProfile> profiles) {
        List<ScanProfile> list = profiles.isEmpty() ? ScanProfile.builtIn() : profiles;
        String selected = profile == null ? ScanProfile.STANDARD : profile.getValue().id();
        if (profile != null && profile.getValue() != null && ids(list).equals(ids(currentProfiles()))) {
            return;
        }
        ScanProfile chosen = list.stream().filter(p -> p.id().equals(selected)).findFirst().orElse(
                list.stream().filter(p -> p.id().equals(ScanProfile.STANDARD)).findFirst().orElse(list.getFirst()));
        profile = new SegmentedControl<>(list, ScanProfile::name, chosen);
        profile.setAccessibleText("Profile");
        for (int i = 0; i < list.size(); i++) {
            Tips.install(profile.segments().get(i), list.get(i).description());
            profile.segments().get(i).setAccessibleHelp(list.get(i).description());
        }
        profile.valueProperty().addListener((o, a, b) -> {
            applyProfile(b);
            edited();
        });
        profileSlot.getChildren().setAll(profile);
        profileSlot.setAlignment(Pos.CENTER_LEFT);
        profile.setDisable(running);
    }

    private List<ScanProfile> currentProfiles() {
        List<ScanProfile> out = new ArrayList<>();
        if (profile != null) {
            for (var segment : profile.segments()) {
                out.add((ScanProfile) segment.getUserData());
            }
        }
        return out;
    }

    private static List<String> ids(List<ScanProfile> profiles) {
        return profiles.stream().map(ScanProfile::id).toList();
    }

    /** Selects a profile by id; unknown ids are ignored. */
    void selectProfile(String id) {
        currentProfiles().stream().filter(p -> p.id().equals(id)).findFirst().ifPresent(profile::setValue);
    }

    void setTarget(String text) {
        target.setText(text == null ? "" : text);
        target.positionCaret(target.getText().length());
    }

    /** Fills the target only when the user has not typed one. */
    void suggestTarget(String text) {
        if (text != null && !text.isBlank() && target.getText().isBlank()) {
            setTarget(text);
        }
    }

    void setTiming(ScanTiming value) {
        if (value != null) {
            timing.setValue(value);
        }
    }

    /** Shows a request in the form (a stored scan, a retry). */
    void show(ScanRequest request) {
        quiet = true;
        try {
            selectProfile(request.profileId());
            engine.setValue(request.engine());
            setTarget(request.targets());
            ports.setText(request.ports());
            if (request.timing() != null) {
                timing.setValue(request.timing());
            }
            discover.setSelected(request.discoverHosts());
            scanPorts.setSelected(request.scanPorts());
            services.setSelected(request.detectServices());
            os.setSelected(request.detectOs());
            nmapArgs.setText(String.join(" ", request.extraNmapArguments()));
        } finally {
            quiet = false;
        }
        updatePortsEnabled();
        edited();
    }

    /** Nmap's availability: an unavailable engine is disabled and says why. */
    void setNmapAvailability(Availability availability) {
        nmapAvailability = availability;
        if (availability != null && !availability.available() && engine.getValue() == ScanEngineKind.NMAP) {
            engine.setValue(ScanEngineKind.BUILT_IN);
        }
        engine.setDisabled(ScanEngineKind.NMAP, availability != null && !availability.available());
        if (availability != null) {
            engine.segments().get(ScanEngineKind.NMAP.ordinal()).setAccessibleHelp(availability.available()
                    ? availability.title() : availability.title() + ". " + availability.reason());
        }
        updateEngineNote();
    }

    Availability nmapAvailability() {
        return nmapAvailability;
    }

    /** The request the form describes now. */
    ScanRequest request() {
        ScanProfile chosen = profile.getValue();
        boolean isCustom = ScanProfile.CUSTOM.equals(chosen.id());
        ScanEngineKind kind = engine.getValue();
        boolean portsOn = isCustom ? scanPorts.isSelected() : chosen.scanPorts();
        List<String> extra = isCustom && kind == ScanEngineKind.NMAP ? arguments(nmapArgs.getText()) : List.of();
        return new ScanRequest(target.getText(), portsOn ? ports.getText() : "", chosen.id(), kind,
                isCustom ? discover.isSelected() : chosen.discoverHosts(), portsOn,
                portsOn && (isCustom ? services.isSelected() : chosen.detectServices()),
                isCustom ? os.isSelected() : chosen.detectOs(), timing.getValue(), extra, false);
    }

    static List<String> arguments(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        return Arrays.stream(text.strip().split("\\s+")).toList();
    }

    // What the screen shows ------------------------------------------------------------------------

    void showPlan(String sentence, List<String> warnings, List<String> command) {
        clearFieldErrors();
        setPlanText(sentence, false);
        boolean nmap = engine.getValue() == ScanEngineKind.NMAP && command != null && !command.isEmpty();
        commandLine.setText(nmap ? String.join(" ", command) : "");
        Tips.install(commandLine, nmap ? commandLine.getText() : null);
        commandLine.setAccessibleText(nmap ? "Nmap command line: " + commandLine.getText() : null);
        show(commandLine, nmap);
        showWarnings(warnings);
    }

    void showPrompt(String sentence) {
        clearFieldErrors();
        setPlanText(sentence, false);
        show(commandLine, false);
        showWarnings(List.of());
    }

    /** Shows the problem under its field; OTHER problems in the plan line. */
    void showSpecError(InvalidSpecException problem) {
        clearFieldErrors();
        String text = problem.getMessage() + (problem.advice().isBlank() ? "" : " " + problem.advice());
        FormField field = fieldOf(problem.field());
        if (field != null) {
            field.showError(text);
            setPlanText(ScanWords.FIX_FIELD, false);
        } else {
            setPlanText(text, true);
        }
        show(commandLine, false);
        showWarnings(List.of());
    }

    /** Puts the keyboard on the field of the problem and selects the offending part. */
    void focusSpecError(InvalidSpecException problem) {
        TextField field = switch (problem.field()) {
            case TARGETS -> target;
            case PORTS -> ports;
            case NMAP_ARGUMENTS -> nmapArgs;
            case OTHER -> null;
        };
        if (field == null || !field.isVisible() || field.isDisabled()) {
            return;
        }
        field.requestFocus();
        int[] range = problem.field() == InvalidSpecException.Field.NMAP_ARGUMENTS
                ? argumentRange(field.getText(), problem.position())
                : tokenRange(field.getText(), problem.position(), problem.token());
        if (range != null) {
            field.selectRange(range[0], range[1]);
        }
    }

    /**
     * The characters of the offending token in the field's text: the position counts from the
     * trimmed text; without a token the rest of that word is selected. Null when unknown.
     */
    static int[] tokenRange(String text, int position, String token) {
        if (text == null || position < 0) {
            return token == null || text == null || !text.contains(token) ? null
                    : new int[]{text.indexOf(token), text.indexOf(token) + token.length()};
        }
        int lead = text.length() - text.stripLeading().length();
        int from = Math.min(text.length(), lead + position);
        int to;
        if (token != null && !token.isEmpty()) {
            to = Math.min(text.length(), from + token.length());
        } else {
            to = from;
            while (to < text.length() && text.charAt(to) != ',' && !Character.isWhitespace(text.charAt(to))) {
                to++;
            }
        }
        return new int[]{from, to};
    }

    /** The characters of the {@code index}th whitespace-separated argument. */
    static int[] argumentRange(String text, int index) {
        if (text == null || index < 0) {
            return null;
        }
        int i = 0;
        int n = 0;
        while (i < text.length()) {
            while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
                i++;
            }
            int from = i;
            while (i < text.length() && !Character.isWhitespace(text.charAt(i))) {
                i++;
            }
            if (from < i) {
                if (n == index) {
                    return new int[]{from, i};
                }
                n++;
            }
        }
        return null;
    }

    void showTargetError(String text) {
        clearFieldErrors();
        targetField.showError(text);
        setPlanText(ScanWords.FIX_FIELD, false);
    }

    boolean hasFieldError() {
        return targetField.invalid() || portsField.invalid() || nmapArgsField.invalid();
    }

    /** While a scan runs the options are locked and Start becomes Stop. */
    void setRunning(boolean value) {
        running = value;
        Buttons.asStop(start, value, "Start scan", Icon.PLAY);
        start.setAccessibleText(value ? "Stop the scan" : "Start scan");
        Tips.install(start, value ? "Stop the scan" : "Start scan  (Ctrl+Enter)");
        for (Node node : List.of(target, ports, engine, custom)) {
            node.setDisable(value);
        }
        profile.setDisable(value);
        if (!value) {
            updatePortsEnabled();
        }
    }

    void setStarting(boolean value) {
        start.setDisable(value);
    }

    void stop() {
        debounce.stop();
    }

    // Internals ------------------------------------------------------------------------------------

    private void edited() {
        if (quiet) {
            return;
        }
        debounce.playFromStart();
    }

    private void applyProfile(ScanProfile chosen) {
        if (chosen == null) {
            return;
        }
        boolean isCustom = ScanProfile.CUSTOM.equals(chosen.id());
        boolean was = quiet;
        quiet = true;
        try {
            ports.setText(chosen.ports());
            if (!isCustom) {
                discover.setSelected(chosen.discoverHosts());
                scanPorts.setSelected(chosen.scanPorts());
                services.setSelected(chosen.detectServices());
                os.setSelected(chosen.detectOs());
            }
        } finally {
            quiet = was;
        }
        updateCustom();
        updatePortsEnabled();
    }

    private void updateCustom() {
        boolean isCustom = profile != null && ScanProfile.CUSTOM.equals(profile.getValue().id());
        show(custom, isCustom);
        boolean nmap = engine != null && engine.getValue() == ScanEngineKind.NMAP;
        nmapArgs.setDisable(!nmap);
        nmapArgsField.setHelp(nmap ? "Passed to nmap after its allow-list." : "Only the nmap engine uses these.");
    }

    private void updatePortsEnabled() {
        ScanProfile chosen = profile.getValue();
        boolean portsOn = ScanProfile.CUSTOM.equals(chosen.id()) ? scanPorts.isSelected() : chosen.scanPorts();
        ports.setDisable(running || !portsOn);
        ports.setPromptText(portsOn ? "top1000" : "No ports");
        if (!portsOn) {
            portsField.setHelp("This profile scans no ports.");
        } else {
            portsField.setHelp("");
        }
    }

    private void updateEngineNote() {
        boolean nmapMissing = nmapAvailability != null && !nmapAvailability.available();
        if (nmapMissing) {
            engineNote.setText(nmapAvailability.title() + ". " + nmapAvailability.reason()
                    + (nmapAvailability.advice().isBlank() ? "" : " " + nmapAvailability.advice()));
            engineNote.setGraphic(Icons.of(Icon.INFO));
        } else if (engine.getValue() == ScanEngineKind.NMAP && nmapAvailability != null) {
            engineNote.setText(nmapAvailability.title());
            engineNote.setGraphic(null);
        } else {
            engineNote.setText(engine.getValue() == ScanEngineKind.NMAP ? "" : "Connect scans, nothing to install");
            engineNote.setGraphic(null);
        }
        Tips.install(engineNote, engineNote.getText());
        show(engineSettings, nmapMissing);
    }

    private void setPlanText(String text, boolean problem) {
        plan.setText(text);
        plan.getStyleClass().remove("ts-plan-problem");
        plan.setGraphic(problem ? Icons.of(Icon.ALERT_CIRCLE) : null);
        if (problem) {
            plan.getStyleClass().add("ts-plan-problem");
        }
    }

    private void showWarnings(List<String> warnings) {
        if (warnings == null || warnings.isEmpty()) {
            show(planWarnings, false);
            return;
        }
        planWarnings.setTitle(warnings.size() == 1 ? null : "Check before you start");
        planWarnings.setText(String.join("\n", warnings));
        show(planWarnings, true);
    }

    private void clearFieldErrors() {
        targetField.clearState();
        portsField.clearState();
        nmapArgsField.clearState();
    }

    private FormField fieldOf(InvalidSpecException.Field field) {
        return switch (field) {
            case TARGETS -> targetField;
            case PORTS -> portsField;
            case NMAP_ARGUMENTS -> nmapArgsField;
            case OTHER -> null;
        };
    }

    /** Current plan sentence; for tests. */
    String planText() {
        return plan.getText();
    }

    String targetMessage() {
        return targetField.invalid() ? errorText(targetField) : "";
    }

    String fieldMessage(InvalidSpecException.Field field) {
        FormField f = fieldOf(field);
        return f != null && f.invalid() ? errorText(f) : "";
    }

    private static String errorText(FormField field) {
        return field.getChildren().stream().filter(n -> n instanceof Label l && l.getStyleClass().contains("ts-field-message"))
                .map(n -> ((Label) n).getText()).findFirst().orElse("");
    }

    boolean warningsShown() {
        return planWarnings.isManaged();
    }

    private static VBox labelled(String label, Node control) {
        Label heading = new Label(label.toUpperCase(Locale.ROOT));
        heading.getStyleClass().add("ts-label");
        heading.setLabelFor(control);
        VBox box = new VBox(4, heading, control);
        box.getStyleClass().add("ts-form-field");
        return box;
    }

    private static VBox switchBox(String label, Switch control) {
        control.setAccessibleText(label);
        return labelled(label, control);
    }

    static void show(Node node, boolean shown) {
        node.setManaged(shown);
        node.setVisible(shown);
    }
}
