package com.terrascope.ui.web;

import com.terrascope.core.Fx;
import com.terrascope.model.Availability;
import com.terrascope.model.scan.Severity;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.ProxyStatus;
import com.terrascope.model.web.ScanScope;
import com.terrascope.model.web.SiteNode;
import com.terrascope.model.web.SpiderOptions;
import com.terrascope.model.web.SpiderProgress;
import com.terrascope.model.web.WebFinding;
import com.terrascope.model.web.WebHeader;
import com.terrascope.model.web.WebReviewProfile;
import com.terrascope.service.SpiderJob;
import com.terrascope.service.WebReviewException;
import com.terrascope.service.WebReviewListener;
import com.terrascope.service.WebReviewService;
import com.terrascope.ui.kit.Banner;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.Card;
import com.terrascope.ui.kit.Chip;
import com.terrascope.ui.kit.DialogBox;
import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.SegmentedControl;
import com.terrascope.ui.kit.Theme;
import com.terrascope.ui.kit.Tone;
import com.terrascope.ui.kit.Toolbars;
import com.terrascope.ui.kit.UiWork;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.Font;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Web check (DESIGN §F10): a passive web-application review. A scope/target bar; an intercepting
 * proxy you browse through, or a scope-locked spider; the discovered Sites tree on the left; the
 * selected page's Request, Response and Alerts; all alerts grouped by risk with evidence and
 * remediation; a visible Stop; the proxy port and CA helper; and HTML/JSON report export. A
 * prominent authorised-use and scope banner shows while the proxy or a spider runs. This tier is
 * passive: it sends no attack payloads and the spider submits nothing crafted.
 */
public final class WebCheckView implements View {

    private final UiContext ui;
    private final WebReviewService service;
    private final UiWork.Scope work;

    private final BorderPane root = new BorderPane();
    private final TextField target = new TextField();
    private final SegmentedControl<WebReviewProfile> profile;
    private final Button primary = Buttons.primary("Start");
    private final Button proxyButton = Buttons.secondary("Start proxy");
    private final Button exportHtml = Buttons.ghost("Export HTML");
    private final Button exportJson = Buttons.ghost("Export JSON");
    private final Banner runningBanner = new Banner(Tone.WARNING, "Authorised use",
            "Only review sites you own or are explicitly authorised to test.");
    private final Label proxyInfo = new Label();
    private final ProgressBar progress = new ProgressBar(0);
    private final Label progressLabel = new Label();

    private final TreeView<SiteNode> tree = new TreeView<>();
    private final SegmentedControl<String> detailTabs;
    private final Label detailBody = new Label();
    private final VBox alertsBox = new VBox(8);
    private final Label alertsSummary = new Label();

    private final List<HttpExchange> exchanges = new CopyOnWriteArrayList<>();
    private final List<WebFinding> findings = new CopyOnWriteArrayList<>();
    private volatile SiteNode siteRoot = SiteNode.empty();

    private SpiderJob spider;
    private boolean loaded;
    private boolean disposed;
    private String selectedUrl = "";

    public WebCheckView(UiContext ui) {
        this.ui = Objects.requireNonNull(ui);
        this.service = ui.app().webReviews();
        this.work = new UiWork.Scope(ui.toasts());
        this.profile = new SegmentedControl<>(List.of(WebReviewProfile.PROXY_ONLY, WebReviewProfile.SPIDER),
                WebReviewProfile::label, WebReviewProfile.SPIDER);
        this.detailTabs = new SegmentedControl<>(List.of("Request", "Response", "Alerts"), s -> s, "Response");
        build();
    }

    private void build() {
        target.setPromptText("http://localhost:3000");
        target.setPrefColumnCount(26);
        HBox.setHgrow(target, Priority.ALWAYS);
        primary.setOnAction(e -> onPrimary());
        proxyButton.setOnAction(e -> onProxyToggle());
        exportHtml.setOnAction(e -> export(true));
        exportJson.setOnAction(e -> export(false));
        profile.valueProperty().addListener((o, was, now) -> refreshActions());

        HBox bar = Toolbars.bar(new Label("Target"), target, profile, primary, proxyButton,
                Toolbars.spacer(), exportHtml, exportJson);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(10, 12, 10, 12));

        runningBanner.setVisible(false);
        runningBanner.setManaged(false);
        proxyInfo.getStyleClass().add("ts-caption");
        proxyInfo.setWrapText(true);
        proxyInfo.setMinHeight(Region.USE_PREF_SIZE);
        progress.setVisible(false);
        progress.setManaged(false);
        progress.setMaxWidth(Double.MAX_VALUE);
        progressLabel.getStyleClass().add("ts-caption");
        VBox topExtra = new VBox(6, runningBanner, proxyInfo, new HBox(8, progress, progressLabel));
        ((HBox) topExtra.getChildren().get(2)).setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(progress, Priority.ALWAYS);
        topExtra.setPadding(new Insets(0, 12, 8, 12));

        VBox top = new VBox(bar, topExtra);
        root.setTop(top);

        // Left: the Sites tree
        tree.setShowRoot(false);
        tree.setCellFactory(t -> new SiteCell());
        tree.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> onSelect(now));
        Card sites = new Card("Sites");
        sites.setContent(tree);
        VBox.setVgrow(tree, Priority.ALWAYS);
        sites.setPrefWidth(360);
        sites.setMinWidth(240);

        // Right: detail tabs + alerts by risk
        detailBody.getStyleClass().add("ts-mono");
        detailBody.setFont(Theme.mono(12));
        detailBody.setWrapText(true);
        detailBody.setMinHeight(Region.USE_PREF_SIZE);
        ScrollPane detailScroll = new ScrollPane(detailBody);
        detailScroll.setFitToWidth(true);
        detailScroll.setMinHeight(170);
        detailScroll.setPrefHeight(220);
        VBox.setVgrow(detailScroll, Priority.ALWAYS);
        detailTabs.valueProperty().addListener((o, was, now) -> renderDetail());
        Card detail = new Card("Selected page");
        detail.setContent(new VBox(8, detailTabs, detailScroll));
        detail.setMinHeight(240);
        detail.setPrefHeight(260);
        detail.setMaxHeight(300);

        alertsSummary.getStyleClass().add("ts-caption");
        ScrollPane alertsScroll = new ScrollPane(alertsBox);
        alertsScroll.setFitToWidth(true);
        VBox.setVgrow(alertsScroll, Priority.ALWAYS);
        alertsBox.setPadding(new Insets(4));
        Card alerts = new Card("Alerts by risk");
        alerts.setContent(new VBox(6, alertsSummary, alertsScroll));
        VBox.setVgrow(alerts, Priority.ALWAYS);

        VBox right = new VBox(10, detail, alerts);
        VBox.setVgrow(alerts, Priority.ALWAYS);
        right.setPadding(new Insets(0));

        HBox center = new HBox(12, sites, right);
        HBox.setHgrow(right, Priority.ALWAYS);
        center.setPadding(new Insets(0, 12, 12, 12));
        root.setCenter(center);

        refreshActions();
        renderAlerts();
    }

    // --- actions -------------------------------------------------------------------------------

    private Optional<ScanScope> currentScope() {
        String text = target.getText() == null ? "" : target.getText().trim();
        if (text.isEmpty()) {
            ui.toasts().warning("Enter a target origin first, e.g. http://localhost:3000");
            return Optional.empty();
        }
        try {
            return Optional.of(ScanScope.ofOrigin(text));
        } catch (RuntimeException invalid) {
            ui.toasts().warning("That is not a valid origin. Try http://localhost:3000");
            return Optional.empty();
        }
    }

    private void onPrimary() {
        if (profile.getValue() == WebReviewProfile.SPIDER) {
            if (spider != null && spider.running()) {
                spider.stop();
                return;
            }
            currentScope().ifPresent(this::startSpider);
        } else {
            onProxyToggle();
        }
    }

    private void startSpider(ScanScope scope) {
        if (!scope.allLocal()) {
            confirmNonLocal(scope, () -> launchSpider(scope, true));
        } else {
            launchSpider(scope, false);
        }
    }

    private void confirmNonLocal(ScanScope scope, Runnable onConfirm) {
        DialogBox box = new DialogBox("Review a site you are authorised to test?")
                .text(String.join(", ", scope.nonLocalOrigins()) + " is not on this computer. Only continue if you "
                        + "own these sites or are explicitly authorised to test them. TerraScope only reads what the "
                        + "server sends; it submits nothing crafted.");
        box.cancel("Cancel");
        box.confirm("I am authorised", onConfirm);
        box.show(ui.dialogs(), true);
    }

    private void launchSpider(ScanScope scope, boolean nonLocalConfirmed) {
        service.clear();
        exchanges.clear();
        findings.clear();
        siteRoot = SiteNode.empty();
        try {
            spider = service.spider(scope, SpiderOptions.defaults(), nonLocalConfirmed, listener());
            setRunning(true, scope, "Spidering " + String.join(", ", scope.includedOrigins()));
            spider.result().whenComplete((p, error) -> Fx.run(() -> {
                if (!disposed) {
                    setRunning(false, scope, "");
                    ui.toasts().success("Spider finished: " + findings.size() + " findings");
                }
            }));
        } catch (WebReviewException e) {
            onRefused(e);
        }
    }

    private void onProxyToggle() {
        ProxyStatus status = service.proxyStatus();
        if (status.running()) {
            service.stopProxy();
            refreshProxyInfo();
            refreshActions();
            return;
        }
        currentScope().ifPresent(scope -> {
            try {
                ProxyStatus started = service.startProxy(scope, listener());
                proxyInfo.setText(proxyHelp(started));
                setRunning(true, scope, "");
                refreshActions();
            } catch (WebReviewException e) {
                onRefused(e);
            }
        });
    }

    private void onRefused(WebReviewException e) {
        switch (e.kind()) {
            case NOT_ACKNOWLEDGED, CONFIRM_NON_LOCAL -> ui.toasts().warning(e.getMessage());
            default -> ui.toasts().error(e.getMessage(), e.advice());
        }
    }

    private void export(boolean html) {
        WebReviewService svc = service;
        List<String> origins = currentScope().map(ScanScope::includedOrigins).orElse(List.of());
        boolean spidered = profile.getValue() == WebReviewProfile.SPIDER;
        work.run(() -> {
            var data = new com.terrascope.web.WebReviewReport.Data(origins, java.time.Instant.now(), spidered,
                    svc.findings(), svc.exchanges(), svc.siteTree());
            String text = html ? com.terrascope.web.WebReviewReport.html(data)
                    : com.terrascope.web.WebReviewReport.json(data);
            Path dir = ui.app().paths().exports();
            Files.createDirectories(dir);
            Path file = dir.resolve("web-review-" + System.currentTimeMillis() + (html ? ".html" : ".json"));
            Files.writeString(file, text);
            return file;
        }, file -> ui.toasts().success("Report written to " + file));
    }

    // --- listener ------------------------------------------------------------------------------

    private WebReviewListener listener() {
        return new WebReviewListener() {
            @Override
            public void onExchange(HttpExchange exchange) {
                Fx.run(() -> {
                    exchanges.add(exchange);
                    if (selectedUrl.isEmpty()) {
                        renderDetail();
                    }
                });
            }

            @Override
            public void onFinding(WebFinding finding) {
                Fx.run(() -> {
                    findings.add(finding);
                    renderAlerts();
                });
            }

            @Override
            public void onSiteTree(SiteNode root) {
                Fx.run(() -> {
                    siteRoot = root;
                    rebuildTree();
                });
            }

            @Override
            public void onProgress(SpiderProgress p) {
                Fx.run(() -> {
                    progress.setProgress(p.fraction());
                    progressLabel.setText(p.fetched() + " fetched, " + p.queued() + " queued, "
                            + p.findings() + " findings");
                });
            }
        };
    }

    // --- rendering -----------------------------------------------------------------------------

    private void setRunning(boolean running, ScanScope scope, String message) {
        runningBanner.setVisible(running);
        runningBanner.setManaged(running);
        if (running) {
            runningBanner.setText("Scope: " + String.join(", ", scope.includedOrigins())
                    + ". Only review sites you own or are explicitly authorised to test. This tier is passive.");
        }
        boolean spidering = running && profile.getValue() == WebReviewProfile.SPIDER;
        progress.setVisible(spidering);
        progress.setManaged(spidering);
        progressLabel.setText(message);
        refreshActions();
    }

    private void refreshActions() {
        boolean spiderMode = profile.getValue() == WebReviewProfile.SPIDER;
        boolean spiderRunning = spider != null && spider.running();
        boolean proxyRunning = service.proxyStatus().running();
        if (spiderMode) {
            primary.setText(spiderRunning ? "Stop" : "Start spider");
            proxyButton.setVisible(false);
            proxyButton.setManaged(false);
        } else {
            primary.setText(proxyRunning ? "Stop proxy" : "Start proxy");
            proxyButton.setVisible(false);
            proxyButton.setManaged(false);
        }
        refreshProxyInfo();
    }

    private void refreshProxyInfo() {
        ProxyStatus status = service.proxyStatus();
        boolean show = status.running();
        proxyInfo.setVisible(show);
        proxyInfo.setManaged(show);
        if (show) {
            proxyInfo.setText(proxyHelp(status));
        }
    }

    private static String proxyHelp(ProxyStatus status) {
        StringBuilder sb = new StringBuilder("Proxy listening on " + status.endpoint()
                + ". Point your browser's HTTP(S) proxy here to review https. ");
        status.caCertificate().ifPresent(p -> sb.append("Trust the local CA certificate at ").append(p)
                .append(" so the browser accepts intercepted https; it is generated on this computer, its "
                        + "private key never leaves it, and you can remove it when you are done."));
        return sb.toString();
    }

    private void rebuildTree() {
        TreeItem<SiteNode> root = new TreeItem<>(siteRoot);
        for (SiteNode child : siteRoot.children()) {
            root.getChildren().add(toItem(child));
        }
        tree.setRoot(root);
    }

    private TreeItem<SiteNode> toItem(SiteNode node) {
        TreeItem<SiteNode> item = new TreeItem<>(node);
        item.setExpanded(node.size() <= 12);
        for (SiteNode child : node.children()) {
            item.getChildren().add(toItem(child));
        }
        return item;
    }

    private void onSelect(TreeItem<SiteNode> item) {
        selectedUrl = item == null || item.getValue() == null ? "" : item.getValue().url();
        renderDetail();
    }

    private void renderDetail() {
        Optional<HttpExchange> match = exchanges.stream()
                .filter(e -> e.url().equals(selectedUrl)).reduce((a, b) -> b);
        if (selectedUrl.isEmpty() || match.isEmpty()) {
            detailBody.setText(exchanges.isEmpty()
                    ? "Nothing observed yet. Start the proxy and browse, or run the spider."
                    : "Select a page in the Sites tree to see its request, response and alerts.");
            return;
        }
        HttpExchange e = match.get();
        String tab = detailTabs.getValue();
        detailBody.setText(switch (tab) {
            case "Request" -> requestText(e);
            case "Alerts" -> alertsForUrl(e.url());
            default -> responseText(e);
        });
    }

    private static String requestText(HttpExchange e) {
        StringBuilder sb = new StringBuilder(e.method() + " " + e.url() + "\n");
        for (WebHeader h : e.requestHeaders()) {
            sb.append(h.name()).append(": ").append(h.value()).append('\n');
        }
        if (!e.requestBody().isEmpty()) {
            sb.append('\n').append(e.requestBody());
        }
        return sb.toString();
    }

    private static String responseText(HttpExchange e) {
        if (e.failed()) {
            return "Request failed: " + e.error();
        }
        StringBuilder sb = new StringBuilder("HTTP " + e.status() + " " + e.reason() + "\n");
        for (WebHeader h : e.responseHeaders()) {
            sb.append(h.name()).append(": ").append(h.value()).append('\n');
        }
        if (!e.responseBody().isEmpty()) {
            sb.append('\n').append(e.responseBody());
        }
        return sb.toString();
    }

    private String alertsForUrl(String url) {
        List<WebFinding> here = findings.stream().filter(f -> f.url().equals(url)).toList();
        if (here.isEmpty()) {
            return "No alerts on this page.";
        }
        StringBuilder sb = new StringBuilder();
        for (WebFinding f : here) {
            sb.append("[").append(f.severity().label()).append("] ").append(f.name()).append('\n')
                    .append(f.description()).append('\n')
                    .append("Remediation: ").append(f.remediation()).append("\n\n");
        }
        return sb.toString().strip();
    }

    private void renderAlerts() {
        alertsBox.getChildren().clear();
        List<WebFinding> all = new ArrayList<>(findings);
        long high = all.stream().filter(f -> f.severity() == Severity.HIGH).count();
        long medium = all.stream().filter(f -> f.severity() == Severity.MEDIUM).count();
        long low = all.stream().filter(f -> f.severity() == Severity.LOW).count();
        long info = all.stream().filter(f -> f.severity() == Severity.INFO).count();
        alertsSummary.setText(high + " high, " + medium + " medium, " + low + " low, " + info + " info");
        if (all.isEmpty()) {
            alertsBox.getChildren().add(new EmptyState(Icon.SHIELD, "No alerts yet",
                    "Alerts from the passive checks appear here as pages are observed."));
            return;
        }
        for (Severity severity : new Severity[]{Severity.HIGH, Severity.MEDIUM, Severity.LOW, Severity.INFO}) {
            for (WebFinding f : all) {
                if (f.severity() == severity) {
                    alertsBox.getChildren().add(alertCard(f));
                }
            }
        }
    }

    private Node alertCard(WebFinding f) {
        Chip chip = new Chip(variantOf(f.severity()), f.severity().label());
        Label name = new Label(f.name());
        name.setFont(Font.font(Theme.SEMIBOLD, 13));
        HBox header = new HBox(8, chip, name);
        header.setAlignment(Pos.CENTER_LEFT);
        Label where = new Label(f.url() + (f.param().isEmpty() ? "" : "  (" + f.param() + ")")
                + "  ·  confidence " + f.confidence().label() + f.cwe().map(c -> "  ·  " + c).orElse(""));
        where.getStyleClass().add("ts-caption");
        where.setWrapText(true);
        where.setMinHeight(Region.USE_PREF_SIZE);
        Label desc = new Label(f.description());
        desc.setWrapText(true);
        desc.setMinHeight(Region.USE_PREF_SIZE);
        VBox box = new VBox(4, header, where, desc);
        if (!f.evidence().isEmpty()) {
            Label ev = new Label(f.evidence());
            ev.setFont(Theme.mono(11));
            ev.setWrapText(true);
            ev.setMinHeight(Region.USE_PREF_SIZE);
            box.getChildren().add(ev);
        }
        Label rem = new Label("Remediation: " + f.remediation());
        rem.setWrapText(true);
        rem.setMinHeight(Region.USE_PREF_SIZE);
        box.getChildren().add(rem);
        box.getStyleClass().add("ts-card");
        box.setPadding(new Insets(10));
        return box;
    }

    private static Chip.Variant variantOf(Severity severity) {
        return switch (severity) {
            case HIGH -> Chip.Variant.DANGER;
            case MEDIUM -> Chip.Variant.WARNING;
            case LOW -> Chip.Variant.INFO;
            case INFO -> Chip.Variant.NEUTRAL;
        };
    }

    private void loadFromService() {
        Availability availability = service.availability();
        if (!availability.available()) {
            runningBanner.setVisible(false);
            runningBanner.setManaged(false);
        }
        exchanges.clear();
        exchanges.addAll(service.exchanges());
        findings.clear();
        findings.addAll(service.findings());
        siteRoot = service.siteTree();
        rebuildTree();
        renderAlerts();
        renderDetail();
        refreshActions();
        loaded = true;
    }

    // --- View ----------------------------------------------------------------------------------

    @Override
    public String id() {
        return ViewIds.WEB;
    }

    @Override
    public String title() {
        return "Web check";
    }

    @Override
    public Node node() {
        return root;
    }

    @Override
    public void onShown() {
        loadFromService();
    }

    @Override
    public void onHidden() {
    }

    @Override
    public void dispose() {
        disposed = true;
        work.close();
    }

    // --- shot support --------------------------------------------------------------------------

    /** True once the screen has loaded its session data; for snapshots. */
    public boolean loaded() {
        return loaded;
    }

    /** Selects the first node whose URL ends with {@code suffix}; for snapshots. */
    public void selectUrlEndingWith(String suffix) {
        selectInTree(tree.getRoot(), suffix);
    }

    /** Sets the target, switches to the proxy, starts it and refreshes; for snapshots. */
    public void startProxyForShot(String origin) {
        target.setText(origin);
        profile.setValue(WebReviewProfile.PROXY_ONLY);
        onProxyToggle();
        loadFromService();
    }

    private boolean selectInTree(TreeItem<SiteNode> item, String suffix) {
        if (item == null) {
            return false;
        }
        if (item.getValue() != null && item.getValue().url().endsWith(suffix) && !item.getValue().url().isEmpty()) {
            item.setExpanded(true);
            tree.getSelectionModel().select(item);
            return true;
        }
        for (TreeItem<SiteNode> child : item.getChildren()) {
            if (selectInTree(child, suffix)) {
                item.setExpanded(true);
                return true;
            }
        }
        return false;
    }

    private final class SiteCell extends TreeCell<SiteNode> {
        @Override
        protected void updateItem(SiteNode node, boolean empty) {
            super.updateItem(node, empty);
            if (empty || node == null) {
                setText(null);
                setGraphic(null);
                return;
            }
            String label = node.label().isEmpty() ? "/" : node.label();
            HBox row = new HBox(6);
            row.setAlignment(Pos.CENTER_LEFT);
            Label name = new Label(label);
            if (!node.inScope()) {
                name.getStyleClass().add("ts-caption");
            }
            row.getChildren().add(name);
            node.worst().ifPresent(sev -> row.getChildren().add(new Chip(variantOf(sev), sev.label())));
            if (!node.inScope()) {
                row.getChildren().add(new Label("off-scope"));
            }
            setText(null);
            setGraphic(row);
        }
    }
}
