package com.terrascope.ui.scan;

import com.terrascope.model.scan.Finding;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.OsGuess;
import com.terrascope.model.scan.PortChange;
import com.terrascope.model.scan.PortGroup;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.model.scan.ServiceInfo;
import com.terrascope.model.scan.TlsInfo;
import com.terrascope.ui.kit.Banner;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.Chip;
import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.StateMark;
import com.terrascope.ui.kit.Tables;
import com.terrascope.ui.kit.Tone;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableView;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * The right side of the scanner: one device in detail. A header with address, name, state, the OS
 * guess (confidence and, on request, its evidence) and the hand-offs (Open in Terminal, Show on
 * map, Filter capture, Scan this device), then tabs: Ports (dense, port-state marks, the grouped
 * rest), Services, TLS, Findings and Changes. Use on the JavaFX thread.
 */
final class HostDetail {

    enum Page { PORTS, SERVICES, TLS, FINDINGS, CHANGES }

    /** What the hand-off buttons do; the screen fills these in. */
    record HandOffs(Consumer<Host> terminal, Consumer<Host> map, Consumer<Host> capture, Consumer<Host> scan) {
    }

    private final ZoneId zone;
    private final StackPane root = new StackPane();
    private final VBox content = new VBox();
    private final Label address = new Label();
    private final Label name = new Label();
    private final HBox chips = new HBox(6);
    private final Label status = new Label();
    private final Label facts = new Label();
    private final HBox osRow = new HBox(8);
    private final Label osText = new Label();
    private final Hyperlink why = new Hyperlink("Why this guess");
    private final VBox evidence = new VBox(2);
    private final VBox notices = new VBox(8);
    private final TabPane tabs = new TabPane();
    private final Tab portsTab = new Tab("Ports");
    private final Tab servicesTab = new Tab("Services");
    private final Tab tlsTab = new Tab("TLS");
    private final Tab findingsTab = new Tab("Findings");
    private final Tab changesTab = new Tab("Changes");
    private final TableView<PortResult> ports = Tables.dense(new TableView<>());
    private final Label portsPlaceholder = new Label();
    private final FlowPane otherPorts = new FlowPane(16, 4);
    private final VBox services = newPage();
    private final VBox tls = newPage();
    private final VBox findings = newPage();
    private final VBox changes = newPage();
    private final Button terminal = Buttons.compact(Buttons.withIcon(Buttons.secondary("Open in Terminal"), Icon.TERMINAL));
    private final Button map = Buttons.compact(Buttons.withIcon(Buttons.secondary("Show on map"), Icon.MAP_PIN));
    private final Button capture = Buttons.compact(Buttons.withIcon(Buttons.secondary("Filter capture"), Icon.FILTER));
    private final Button scanThis = Buttons.compact(Buttons.withIcon(Buttons.secondary("Scan this device"), Icon.CROSSHAIR));
    private HandOffs handOffs = new HandOffs(h -> { }, h -> { }, h -> { }, h -> { });
    private Host host;
    private String shownAddress;

    HostDetail(ZoneId zone) {
        this.zone = zone;
        root.getStyleClass().add("ts-host-detail");
        root.setMinSize(0, 0);

        address.getStyleClass().addAll("ts-title", "ts-host-address");
        address.setMinWidth(Region.USE_PREF_SIZE);
        name.getStyleClass().addAll("ts-body", "ts-secondary");
        name.setMinWidth(0);
        chips.setAlignment(Pos.CENTER_LEFT);
        HBox titleRow = new HBox(12, address, name, chips);
        titleRow.setAlignment(Pos.BASELINE_LEFT);

        status.getStyleClass().add("ts-state-label");
        facts.getStyleClass().add("ts-caption");
        facts.setMinWidth(0);
        HBox statusRow = new HBox(12, status, facts);
        statusRow.setAlignment(Pos.CENTER_LEFT);

        Label osLabel = new Label("OS GUESS");
        osLabel.getStyleClass().add("ts-label");
        osText.getStyleClass().add("ts-body");
        osText.setMinWidth(0);
        why.setOnAction(e -> toggleEvidence());
        osRow.getChildren().addAll(osLabel, osText, why);
        osRow.setAlignment(Pos.BASELINE_LEFT);
        evidence.getStyleClass().add("ts-os-evidence");
        ScanForm.show(evidence, false);

        terminal.setOnAction(e -> act(handOffs.terminal()));
        map.setOnAction(e -> act(handOffs.map()));
        capture.setOnAction(e -> act(handOffs.capture()));
        scanThis.setOnAction(e -> act(handOffs.scan()));
        HBox actions = new HBox(8, terminal, map, capture, scanThis);
        actions.setAlignment(Pos.CENTER_LEFT);

        VBox header = new VBox(6, titleRow, statusRow, osRow, evidence, actions, notices);
        header.getStyleClass().add("ts-host-header");
        ScanForm.show(notices, false);

        ports.getColumns().addAll(List.of(
                Tables.mono("Port", PortResult::label, 9),
                Tables.graphic("State", PortResult::state, StateMark::port, 130),
                Tables.text("Service", p -> ScanWords.serviceName(p.service()), 110),
                Tables.text("Product", p -> ScanWords.productLine(p.service()), 220),
                reasonColumn()));
        ports.setAccessibleText("Ports of this device");
        portsPlaceholder.getStyleClass().add("ts-caption");
        portsPlaceholder.setWrapText(true);
        ports.setPlaceholder(portsPlaceholder);
        VBox.setVgrow(ports, Priority.ALWAYS);
        otherPorts.getStyleClass().add("ts-other-ports");
        VBox portsPage = new VBox(ports, otherPorts);
        portsPage.setMinHeight(0);
        portsTab.setContent(portsPage);
        servicesTab.setContent(scroll(services));
        tlsTab.setContent(scroll(tls));
        findingsTab.setContent(scroll(findings));
        changesTab.setContent(scroll(changes));
        tabs.getTabs().addAll(portsTab, servicesTab, tlsTab, findingsTab, changesTab);
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.setMinHeight(0);
        VBox.setVgrow(tabs, Priority.ALWAYS);

        content.getChildren().addAll(header, tabs);
        content.setMinSize(0, 0);
        content.getStyleClass().add("ts-host-content");
    }

    private static javafx.scene.control.TableColumn<PortResult, String> reasonColumn() {
        var column = Tables.<PortResult>mono("Reason", p -> p.reason() == null ? "" : p.reason(), 14);
        column.getStyleClass().add("ts-secondary");
        return column;
    }

    Node node() {
        return root;
    }

    void setHandOffs(HandOffs value) {
        handOffs = value;
    }

    /** Shows a state instead of a device (ready, nothing selected). */
    void showState(Node state) {
        host = null;
        shownAddress = null;
        root.getChildren().setAll(state);
    }

    String shownAddress() {
        return shownAddress;
    }

    Page page() {
        int index = tabs.getSelectionModel().getSelectedIndex();
        return Page.values()[Math.max(0, index)];
    }

    void select(Page page) {
        tabs.getSelectionModel().select(page.ordinal());
    }

    String tabText(Page page) {
        return tabs.getTabs().get(page.ordinal()).getText();
    }

    /** Renders the device {@code address} of {@code session}. */
    void show(ScanSession session, String address) {
        Host next = session.host(address).orElse(null);
        if (next == null) {
            showState(new EmptyState(Icon.MONITOR, "Select a device", "Choose a device in the list to see its ports, "
                    + "services and certificates."));
            return;
        }
        boolean switched = !address.equals(shownAddress);
        host = next;
        shownAddress = address;
        if (root.getChildren().size() != 1 || root.getChildren().getFirst() != content) {
            root.getChildren().setAll(content);
        }
        ScanSession.Mark mark = session.mark(address);
        boolean gone = mark == ScanSession.Mark.REMOVED;
        renderHeader(next, session.isFresh(address), gone);
        renderNotices(session, gone);
        renderPorts(next, session, gone);
        renderServices(next);
        renderTls(next);
        List<Finding> found = gone ? List.of() : session.findings(address);
        renderFindings(found, session);
        renderChanges(session, address);
        portsTab.setText(next.probedPortCount() == 0 ? "Ports" : "Ports " + next.openPortCount());
        findingsTab.setText(found.isEmpty() ? "Findings" : "Findings " + found.size());
        int changeCount = session.changeCount(address);
        changesTab.setText(changeCount == 0 ? "Changes" : "Changes " + changeCount);
        if (switched) {
            ScanForm.show(evidence, false);
            why.setText("Why this guess");
        }
        terminal.setDisable(gone);
        capture.setDisable(false);
    }

    // Header ---------------------------------------------------------------------------------------

    private void renderHeader(Host next, boolean fresh, boolean gone) {
        address.setText(next.address());
        name.setText(next.hostnames().isEmpty() ? (next.vendor() == null ? "" : next.vendor()) : next.hostnames().getFirst());
        List<Node> chipNodes = new ArrayList<>();
        if (fresh) {
            chipNodes.add(new Chip(Chip.Variant.NEW, "NEW"));
        }
        if (next.gateway()) {
            chipNodes.add(new Chip(Chip.Variant.INFO, "Gateway"));
        }
        if (gone) {
            chipNodes.add(new Chip(Chip.Variant.DANGER, com.terrascope.ui.kit.Glyph.DASH, "Gone"));
        }
        chips.getChildren().setAll(chipNodes);
        boolean up = next.status() == Host.Status.UP && !gone;
        StateMark.update(status, up ? StateMark.Kind.ON : StateMark.Kind.OFF, gone ? "Not found" : switch (next.status()) {
            case UP -> "Up";
            case DOWN -> "Down";
            case UNKNOWN -> "Unknown";
        });
        List<String> parts = new ArrayList<>();
        String line = ScanWords.statusLine(next);
        int comma = line.indexOf(", ");
        if (comma > 0) {
            parts.add(line.substring(comma + 2));
        } else if (line.contains(" · ")) {
            parts.add(line.substring(line.indexOf(" · ") + 3));
        }
        if (next.mac() != null) {
            parts.add(next.mac() + (next.vendor() == null ? "" : " " + next.vendor()));
        }
        facts.setText(String.join(" · ", parts));
        if (next.osGuesses().isEmpty()) {
            osText.setText("None. " + (next.ports().isEmpty() ? "Ports were not scanned." : "Nothing pointed to a system."));
            why.setVisible(false);
            why.setManaged(false);
            evidence.getChildren().clear();
        } else {
            OsGuess best = next.osGuesses().getFirst();
            osText.setText(ScanWords.osLine(best));
            boolean hasEvidence = next.osGuesses().stream().anyMatch(g -> !g.evidence().isEmpty())
                    || next.osGuesses().size() > 1;
            why.setVisible(hasEvidence);
            why.setManaged(hasEvidence);
            evidence.getChildren().clear();
            for (OsGuess guess : next.osGuesses()) {
                if (guess != best) {
                    evidence.getChildren().add(caption("Also possible: " + ScanWords.osLine(guess)));
                }
                for (String reason : guess.evidence()) {
                    evidence.getChildren().add(caption("· " + reason));
                }
            }
        }
    }

    private void toggleEvidence() {
        boolean open = !evidence.isVisible();
        ScanForm.show(evidence, open);
        why.setText(open ? "Hide the reasons" : "Why this guess");
    }

    private void renderNotices(ScanSession session, boolean gone) {
        notices.getChildren().clear();
        if (gone) {
            ScanRecord earlier = session.previous();
            notices.getChildren().add(new Banner(Tone.INFO, "This device did not answer in this scan. It was up in the scan of "
                    + (earlier == null ? "the earlier scan" : Formats.dateTime(earlier.startedAt(), zone)) + "."));
        }
        ScanForm.show(notices, !notices.getChildren().isEmpty());
    }

    // Ports ----------------------------------------------------------------------------------------

    private void renderPorts(Host next, ScanSession session, boolean gone) {
        ports.getItems().setAll(next.ports());
        if (next.probedPortCount() == 0) {
            portsPlaceholder.setText(session.running() && session.request().scanPorts()
                    ? "Ports appear here as they are scanned."
                    : session.request().scanPorts() ? "No ports of this device were scanned."
                    : "This scan did not look at ports. Choose Quick, Standard or Deep to see them.");
        } else {
            portsPlaceholder.setText("No port is worth listing one by one; the rest is summed up below.");
        }
        otherPorts.getChildren().clear();
        for (PortGroup group : next.otherPorts()) {
            Label label = StateMark.port(group.state());
            label.setText(ScanWords.groupWords(group));
            otherPorts.getChildren().add(label);
        }
        if (!next.otherPorts().isEmpty()) {
            Label heading = new Label("NOT LISTED");
            heading.getStyleClass().add("ts-label");
            otherPorts.getChildren().addFirst(heading);
        }
        ScanForm.show(otherPorts, !next.otherPorts().isEmpty());
    }

    // Services -------------------------------------------------------------------------------------

    private void renderServices(Host next) {
        services.getChildren().clear();
        int shown = 0;
        for (PortResult port : next.ports()) {
            ServiceInfo service = port.service();
            if (service == null || port.state() != PortState.OPEN || shown >= 200) {
                continue;
            }
            shown++;
            VBox block = block();
            Label title = new Label(port.label() + "  " + service.name());
            title.getStyleClass().addAll("ts-body-strong", "ts-mono-title");
            block.getChildren().add(title);
            String product = ScanWords.productLine(service);
            if (!product.isBlank()) {
                block.getChildren().add(body(product));
            }
            block.getChildren().add(caption(ScanWords.methodWords(service)));
            if (service.banner() != null && !service.banner().isBlank()) {
                Label banner = new Label(service.banner());
                banner.getStyleClass().addAll("ts-mono", "ts-banner-text-block");
                banner.setWrapText(true);
                banner.setMinHeight(Region.USE_PREF_SIZE);
                banner.setAccessibleText("Banner: " + service.banner());
                block.getChildren().addAll(fieldLabel("Banner"), banner);
            }
            if (!service.attributes().isEmpty()) {
                GridPane grid = grid();
                int row = 0;
                for (Map.Entry<String, String> entry : new TreeMap<>(service.attributes()).entrySet()) {
                    addRow(grid, row++, entry.getKey(), entry.getValue(), true);
                }
                block.getChildren().add(grid);
            }
            services.getChildren().add(block);
        }
        if (shown == 0) {
            services.getChildren().add(caption(next.openPortCount() == 0 ? "No open ports, so no services."
                    : "Services were not identified in this scan. Standard and Deep identify them."));
        }
    }

    // TLS ------------------------------------------------------------------------------------------

    private void renderTls(Host next) {
        tls.getChildren().clear();
        int shown = 0;
        for (PortResult port : next.ports()) {
            TlsInfo info = port.service() == null ? null : port.service().tls();
            if (info == null) {
                continue;
            }
            shown++;
            VBox block = block();
            Label title = new Label(port.label() + "  " + port.service().name());
            title.getStyleClass().add("ts-body-strong");
            HBox state = new HBox(6);
            state.setAlignment(Pos.CENTER_LEFT);
            if (info.expired()) {
                state.getChildren().add(new Chip(Chip.Variant.DANGER, "Expired"));
            } else {
                state.getChildren().add(new Chip(Chip.Variant.SUCCESS, "In date"));
            }
            if (info.selfSigned()) {
                state.getChildren().add(new Chip(Chip.Variant.NEUTRAL, "Self-signed"));
            }
            HBox head = new HBox(12, title, state);
            head.setAlignment(Pos.CENTER_LEFT);
            GridPane grid = grid();
            int row = 0;
            addRow(grid, row++, "Subject", info.subject(), false);
            addRow(grid, row++, "Issuer", info.issuer(), false);
            if (!info.subjectAltNames().isEmpty()) {
                addRow(grid, row++, "Other names", String.join(", ", info.subjectAltNames()), true);
            }
            addRow(grid, row++, "Valid from", date(info.notBefore()), false);
            addRow(grid, row++, "Valid until", date(info.notAfter()), false);
            addRow(grid, row++, "Protocol", info.protocol(), true);
            addRow(grid, row++, "Cipher suite", info.cipherSuite(), true);
            addRow(grid, row++, "Public key", info.publicKey(), false);
            addRow(grid, row++, "Signature", info.signatureAlgorithm(), false);
            addRow(grid, row++, "SHA-256", info.sha256Fingerprint(), true);
            addRow(grid, row, "Chain", Formats.plural(info.chainLength(), "certificate", "certificates"), false);
            block.getChildren().addAll(head, grid);
            tls.getChildren().add(block);
        }
        if (shown == 0) {
            tls.getChildren().add(caption("No open port of this device answered a TLS handshake."));
        } else {
            tls.getChildren().add(caption("Certificates are read for inspection only; TerraScope did not verify them."));
        }
    }

    private String date(Instant at) {
        return at == null ? "" : Formats.date(at, zone);
    }

    // Findings -------------------------------------------------------------------------------------

    private void renderFindings(List<Finding> found, ScanSession session) {
        findings.getChildren().clear();
        List<Finding> sorted = new ArrayList<>(found);
        sorted.sort((a, b) -> b.severity().compareTo(a.severity()));
        for (Finding finding : sorted) {
            VBox block = block();
            Chip severity = new Chip(ScanWords.severityVariant(finding.severity()), finding.severity().label());
            Label title = new Label(finding.title());
            title.getStyleClass().add("ts-body-strong");
            title.setWrapText(true);
            title.setMinHeight(Region.USE_PREF_SIZE);
            HBox head = new HBox(10, severity, title);
            head.setAlignment(Pos.CENTER_LEFT);
            if (finding.port() != null) {
                Label port = new Label("port " + finding.port());
                port.getStyleClass().addAll("ts-mono", "ts-secondary");
                head.getChildren().add(port);
            }
            block.getChildren().add(head);
            if (finding.detail() != null && !finding.detail().isBlank()) {
                block.getChildren().add(body(finding.detail()));
            }
            if (finding.advice() != null && !finding.advice().isBlank()) {
                Label advice = body("What you can do: " + finding.advice());
                block.getChildren().add(advice);
            }
            findings.getChildren().add(block);
        }
        if (sorted.isEmpty()) {
            findings.getChildren().add(caption(session.running()
                    ? "Findings appear when the scan is finished."
                    : "Nothing about this device needs attention."));
        }
    }

    // Changes --------------------------------------------------------------------------------------

    private void renderChanges(ScanSession session, String address) {
        changes.getChildren().clear();
        switch (session.compare()) {
            case WAITING -> changes.getChildren().add(caption(session.running()
                    ? "Changes appear when the scan is finished and recorded."
                    : "Looking for an earlier scan to compare with."));
            case NOT_RECORDED -> changes.getChildren().add(caption("This scan was not recorded, so it cannot be compared. "
                    + "Scans are recorded while Scans is on in Privacy & recording."));
            case NO_PREVIOUS -> changes.getChildren().add(caption("There is no earlier finished scan of the same targets "
                    + "and ports to compare with."));
            case READY -> {
                ScanRecord earlier = session.previous();
                changes.getChildren().add(caption("Compared with the scan of "
                        + Formats.dateTime(earlier.startedAt(), zone) + "."));
                ScanSession.Mark mark = session.mark(address);
                if (mark == ScanSession.Mark.ADDED) {
                    changes.getChildren().add(changeRow(StateMark.Kind.ADDED, "Added", "New device",
                            "It did not answer in the earlier scan."));
                } else if (mark == ScanSession.Mark.REMOVED) {
                    changes.getChildren().add(changeRow(StateMark.Kind.REMOVED, "Removed", "Gone",
                            "It answered in the earlier scan, not in this one."));
                }
                for (PortChange change : session.changes(address)) {
                    String kind = ScanWords.changeKind(change);
                    StateMark.Kind markKind = switch (kind) {
                        case "Added" -> StateMark.Kind.ADDED;
                        case "Removed" -> StateMark.Kind.REMOVED;
                        default -> StateMark.Kind.CHANGED;
                    };
                    changes.getChildren().add(changeRow(markKind, kind,
                            change.port() + "/" + change.protocol().label(), ScanWords.changeWords(change)));
                }
                if (mark == ScanSession.Mark.NONE) {
                    changes.getChildren().add(body("No changes on this device."));
                }
            }
        }
    }

    private static Node changeRow(StateMark.Kind kind, String word, String what, String detail) {
        Label mark = StateMark.label(kind, word);
        mark.setMinWidth(90);
        mark.setPrefWidth(90);
        Label subject = new Label(what);
        subject.getStyleClass().add("ts-mono");
        subject.setMinWidth(Region.USE_PREF_SIZE);
        subject.setPrefWidth(Math.max(80, Tables.monoWidth(10) - 16));
        Label words = new Label(detail);
        words.getStyleClass().add("ts-body");
        words.setWrapText(true);
        words.setMinWidth(0);
        HBox.setHgrow(words, Priority.ALWAYS);
        HBox row = new HBox(12, mark, subject, words);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("ts-change-row");
        row.setAccessibleText(word + ": " + what + ", " + detail);
        return row;
    }

    // Helpers --------------------------------------------------------------------------------------

    private void act(Consumer<Host> action) {
        if (host != null) {
            action.accept(host);
        }
    }

    private static VBox newPage() {
        VBox box = new VBox(12);
        box.getStyleClass().add("ts-detail-page");
        return box;
    }

    private static ScrollPane scroll(VBox page) {
        ScrollPane pane = new ScrollPane(page);
        pane.setFitToWidth(true);
        pane.getStyleClass().add("edge-to-edge");
        pane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        return pane;
    }

    private static VBox block() {
        VBox block = new VBox(4);
        block.getStyleClass().add("ts-detail-block");
        return block;
    }

    private static Label caption(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("ts-caption");
        label.setWrapText(true);
        label.setMinHeight(Region.USE_PREF_SIZE);
        return label;
    }

    private static Label body(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("ts-body");
        label.setWrapText(true);
        label.setMinHeight(Region.USE_PREF_SIZE);
        return label;
    }

    private static Label fieldLabel(String text) {
        Label label = new Label(text.toUpperCase(java.util.Locale.ROOT));
        label.getStyleClass().add("ts-label");
        return label;
    }

    private static GridPane grid() {
        GridPane grid = new GridPane();
        grid.setHgap(16);
        grid.setVgap(4);
        ColumnConstraints keys = new ColumnConstraints();
        keys.setMinWidth(110);
        ColumnConstraints values = new ColumnConstraints();
        values.setHgrow(Priority.ALWAYS);
        values.setMinWidth(0);
        grid.getColumnConstraints().addAll(keys, values);
        return grid;
    }

    private static void addRow(GridPane grid, int row, String key, String value, boolean mono) {
        if (value == null || value.isBlank()) {
            return;
        }
        Label k = fieldLabel(key);
        Label v = new Label(value);
        v.getStyleClass().add(mono ? "ts-mono" : "ts-body");
        v.setWrapText(true);
        v.setMinHeight(Region.USE_PREF_SIZE);
        v.setMinWidth(0);
        grid.addRow(row, k, v);
        GridPane.setValignment(k, javafx.geometry.VPos.TOP);
    }
}
