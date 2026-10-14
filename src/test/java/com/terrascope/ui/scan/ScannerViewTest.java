package com.terrascope.ui.scan;

import com.terrascope.core.AppContext;
import com.terrascope.core.AppPaths;
import com.terrascope.core.EventBus;
import com.terrascope.demo.SampleServices;
import com.terrascope.demo.SampleTime;
import com.terrascope.dev.FxToolkit;
import com.terrascope.model.Availability;
import com.terrascope.model.net.Neighbor;
import com.terrascope.model.net.NetworkContext;
import com.terrascope.model.net.UpstreamNetwork;
import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.service.NetworkInfoService;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanPlan;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.service.InvalidSpecException;
import com.terrascope.service.ScanException;
import com.terrascope.service.ScanJob;
import com.terrascope.service.ScanListener;
import com.terrascope.service.ScanService;
import com.terrascope.service.TerraScopeException;
import com.terrascope.ui.kit.Banner;
import com.terrascope.ui.kit.Motion;
import com.terrascope.ui.shell.Command;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.NavRequest;
import com.terrascope.ui.shell.Screen;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.View;
import com.terrascope.ui.shell.ViewIds;
import com.terrascope.ui.kit.Icon;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.layout.StackPane;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The scanner screen on the sample services, without a window, through its real lifecycle. */
class ScannerViewTest {

    @TempDir
    Path home;

    private SampleServices services;
    private AppContext app;
    private FakeScans scans;
    private MainShell shell;
    private ScannerView view;
    private final List<String> navigation = Collections.synchronizedList(new ArrayList<>());

    @BeforeAll
    static void toolkit() {
        FxToolkit.start();
        Motion.setAnimationsEnabled(false);
    }

    @BeforeEach
    void setUp(TestInfo info) {
        List<UpstreamNetwork> above = info.getTags().contains("upstream")
                ? List.of(new UpstreamNetwork("192.168.0.1", "192.168.0.0/24")) : List.of();
        services = SampleServices.create(SampleTime.manual(SampleTime.REFERENCE), new EventBus());
        services.signInSampleUser();
        scans = new FakeScans(services.scans());
        app = AppContext.builder(new AppPaths(home), services.events()).demo(true)
                .accounts(services.accounts()).settings(services.settings()).scans(scans)
                .network(withUpstream(services.network(), above)).captures(services.captures()).history(services.history())
                .inventory(services.inventory()).insights(services.insights()).terminals(services.terminals())
                .closeOnExit(services).build();
        shell = FxToolkit.call(() -> {
            MainShell created = new MainShell(app, Clock.fixed(Instant.parse("2026-09-30T08:41:00Z"), ZoneOffset.UTC),
                    List.of(stub(ViewIds.DASHBOARD), new Screen(ViewIds.SCANNER, "Scanner", Icon.CROSSHAIR, ScannerView::new),
                            stub(ViewIds.CAPTURE), stub(ViewIds.TOPOLOGY), stub(ViewIds.TERMINAL), stub(ViewIds.ACCOUNT)));
            new Scene(created.node(), 1440, 900);
            created.start(ViewIds.SCANNER);
            return created;
        });
        view = FxToolkit.call(() -> (ScannerView) shell.view(ViewIds.SCANNER).orElseThrow());
        waitUntil(() -> view.form().planText().startsWith("Standard"));
    }

    @AfterEach
    void tearDown() {
        FxToolkit.run(shell::dispose);
        app.close();
    }

    /** The sample network, behind another router when asked. */
    private static NetworkInfoService withUpstream(NetworkInfoService network, List<UpstreamNetwork> above) {
        return new NetworkInfoService() {
            @Override
            public NetworkContext context() {
                return network.context();
            }

            @Override
            public List<UpstreamNetwork> upstreamNetworks() {
                return above;
            }

            @Override
            public List<Neighbor> neighbors() {
                return network.neighbors();
            }

            @Override
            public Optional<String> vendorOf(String mac) {
                return network.vendorOf(mac);
            }

            @Override
            public Optional<String> serviceName(int port, TransportProtocol protocol) {
                return network.serviceName(port, protocol);
            }
        };
    }

    @Test
    @Tag("upstream")
    void offersToScanTheNetworkAboveToo() {
        waitUntil(() -> !banners(view.feedback()).isEmpty());
        Banner banner = fx(() -> banners(view.feedback()).getFirst());
        assertTrue(fx(banner::getAccessibleText).contains("192.168.0.0/24"));
        FxToolkit.run(() -> button(banner, "Scan both").orElseThrow().fire());
        waitUntil(() -> view.session() != null);
        assertEquals("192.168.1.0/24, 192.168.0.0/24", fx(() -> view.session().request().targets()));
        assertTrue(fx(() -> banners(view.feedback()).stream()
                .noneMatch(b -> b.getAccessibleText().contains("behind another router"))), "gone while it scans");
    }

    private Screen stub(String id) {
        return new Screen(id, id, Icon.GRID, ui -> new View() {
            private final Node node = new StackPane();

            @Override
            public String id() {
                return id;
            }

            @Override
            public String title() {
                return id;
            }

            @Override
            public Node node() {
                return node;
            }

            @Override
            public void accept(NavRequest request) {
                navigation.add(id + ":" + request);
            }
        });
    }

    // Helpers --------------------------------------------------------------------------------------

    private void advance(Duration amount) {
        for (Duration done = Duration.ZERO; done.compareTo(amount) < 0; done = done.plusMillis(50)) {
            services.time().advance(Duration.ofMillis(50));
        }
        settle();
    }

    private void settle() {
        for (int i = 0; i < 3; i++) {
            app.events().drain(Duration.ofSeconds(5));
            FxToolkit.flush();
        }
    }

    private void waitUntil(BooleanSupplier condition) {
        long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!FxToolkit.call(condition::getAsBoolean)) {
            if (System.nanoTime() > end) {
                throw new AssertionError("condition not reached");
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
        settle();
    }

    private <T> T fx(java.util.concurrent.Callable<T> work) {
        return FxToolkit.call(work);
    }

    private void startAndFinish() {
        FxToolkit.run(() -> assertTrue(shell.command(Command.START_SCAN)));
        waitUntil(() -> view.session() != null);
        advance(Duration.ofSeconds(14));
        waitUntil(() -> !view.running());
    }

    private static List<Banner> banners(Parent parent) {
        return parent.getChildrenUnmodifiable().stream().filter(Banner.class::isInstance).map(Banner.class::cast).toList();
    }

    private static Optional<Button> button(Node root, String text) {
        return root.lookupAll(".button").stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> text.equals(b.getText())).findFirst();
    }

    // Tests ----------------------------------------------------------------------------------------

    @Test
    void readyStateFillsTheNetworkAndPlansHonestly() {
        assertEquals("192.168.1.0/24", fx(() -> view.form().target().getText()));
        assertTrue(fx(() -> view.form().planText()).contains("1" + com.terrascope.ui.kit.Formats.THIN + "000 most common ports"));
        assertNull(fx(view::session));
        assertEquals("Ready", fx(view::statusText));
        assertEquals("Start scan", fx(() -> view.form().startButton().getText()));

        FxToolkit.run(() -> view.form().selectProfile(ScanProfile.PING_SWEEP));
        waitUntil(() -> view.form().planText().startsWith("Ping sweep"));
        assertTrue(fx(() -> view.form().ports().isDisabled()));
        FxToolkit.run(() -> view.form().setTarget(""));
        waitUntil(() -> view.form().planText().equals(ScanWords.EMPTY_TARGET));
    }

    @Test
    void aScanRunsBecomesStopAndFinishesWithDevicesAndAComparison() {
        FxToolkit.run(() -> assertTrue(view.handle(Command.START_SCAN)));
        waitUntil(() -> view.session() != null);
        assertEquals("Stop", fx(() -> view.form().startButton().getText()));
        assertTrue(fx(() -> view.form().target().isDisabled()));
        advance(Duration.ofSeconds(4));
        waitUntil(() -> view.session().hostCount() > 0);
        assertTrue(fx(view::progressText).contains(" of "));
        assertNotNull(fx(() -> view.devices().selected()), "the first device found is selected");
        advance(Duration.ofSeconds(10));
        waitUntil(() -> !view.running());
        assertEquals(ScanState.COMPLETED, fx(() -> view.session().state()));
        assertEquals("Start scan", fx(() -> view.form().startButton().getText()));
        assertEquals("Done", fx(view::statusText));
        assertEquals(fx(() -> view.session().addresses(false).size()), fx(() -> view.devices().rows().size()));
        waitUntil(() -> view.session().compare() == ScanSession.Compare.READY);
        assertFalse(fx(() -> view.compareToggle().isDisabled()));
        assertTrue(fx(() -> view.detail().tabText(HostDetail.Page.PORTS)).startsWith("Ports"));
    }

    @Test
    void stopCancelsTheJob() {
        FxToolkit.run(view::startScan);
        waitUntil(() -> view.session() != null && view.session().job() != null);
        advance(Duration.ofSeconds(2));
        FxToolkit.run(() -> view.form().startButton().fire());
        advance(Duration.ofMillis(500));
        waitUntil(() -> !view.running());
        assertEquals(ScanState.CANCELLED, fx(() -> view.session().state()));
        assertEquals("Stopped", fx(view::statusText));
    }

    @Test
    void anInvalidTargetIsShownOnTheFieldAndStartSelectsTheToken() {
        FxToolkit.run(() -> view.form().setTarget("192.168.1.300"));
        waitUntil(() -> !view.form().targetMessage().isEmpty());
        assertTrue(fx(() -> view.form().targetMessage()).contains("192.168.1.300"));
        assertEquals(ScanWords.FIX_FIELD, fx(() -> view.form().planText()));
        FxToolkit.run(view::startScan);
        waitUntil(() -> !view.form().target().getSelectedText().isEmpty());
        assertEquals("192.168.1.300", fx(() -> view.form().target().getSelectedText()));
        assertNull(fx(view::session), "nothing started");
    }

    @Test
    void aPublicTargetIsConfirmedByNameFirst() {
        FxToolkit.run(() -> {
            view.form().setTarget("203.0.113.10");
            view.startScan();
        });
        waitUntil(view::confirmShowing);
        assertNull(fx(view::session));
        Button confirm = fx(() -> button(view.confirmDialog(), "Scan 203.0.113.10").orElseThrow());
        FxToolkit.run(confirm::fire);
        waitUntil(() -> view.session() != null);
        assertTrue(fx(() -> view.session().request().publicTargetsConfirmed()));
        assertFalse(fx(view::confirmShowing));
    }

    @Test
    void startProblemsAreShownInPlaceWithTheirWayOut() {
        record Case(ScanException.Kind kind, String action) {
        }
        for (Case c : List.of(new Case(ScanException.Kind.NOT_ACKNOWLEDGED, null),
                new Case(ScanException.Kind.ALREADY_RUNNING, "Show the running scan"),
                new Case(ScanException.Kind.ENGINE_UNAVAILABLE, "Use the built-in engine"),
                new Case(ScanException.Kind.NEEDS_ADMINISTRATOR, "Use a connect scan"),
                new Case(ScanException.Kind.ENGINE_FAILED, null))) {
            scans.failNext = new ScanException(c.kind(), "Problem " + c.kind(), "Advice " + c.kind());
            FxToolkit.run(view::startScan);
            waitUntil(() -> !banners(view.feedback()).isEmpty());
            Banner banner = fx(() -> banners(view.feedback()).getFirst());
            assertTrue(fx(banner::getAccessibleText).contains("Problem " + c.kind()), c.kind().name());
            if (c.action() != null) {
                assertTrue(fx(() -> button(banner, c.action()).isPresent()), c.kind() + " offers " + c.action());
            }
            assertNull(fx(view::session), "nothing started for " + c.kind());
            Button close = fx(() -> banner.lookupAll(".button").stream().map(Button.class::cast)
                    .filter(b -> "Dismiss".equals(b.getAccessibleText())).findFirst().orElseThrow());
            FxToolkit.run(close::fire);
            waitUntil(() -> banners(view.feedback()).isEmpty());
        }
    }

    @Test
    void anNmapScanThatNeedsAdministratorRightsFailsAndOffersAConnectScan() {
        FxToolkit.run(() -> {
            view.form().selectProfile(ScanProfile.DEEP);
            view.form().engine().setValue(ScanEngineKind.NMAP);
        });
        waitUntil(() -> view.form().planText().startsWith("Deep"));
        FxToolkit.run(view::startScan);
        waitUntil(() -> view.session() != null);
        advance(Duration.ofSeconds(3));
        waitUntil(() -> !view.running());
        assertEquals(ScanState.FAILED, fx(() -> view.session().state()));
        assertEquals(ScanException.Kind.NEEDS_ADMINISTRATOR, fx(() -> view.session().failure().kind()));
        Banner failed = fx(() -> banners(view.feedback()).stream()
                .filter(b -> b.getAccessibleText().startsWith("The scan failed")).findFirst().orElseThrow());
        Button retry = fx(() -> button(failed, "Use a connect scan").orElseThrow());
        FxToolkit.run(retry::fire);
        waitUntil(() -> view.running());
        assertFalse(fx(() -> view.session().request().detectOs()));
        assertEquals(ScanProfile.CUSTOM, fx(() -> view.form().profile().getValue().id()));
    }

    @Test
    void aScanStartedElsewhereIsFollowedAndRejoinedAfterHiding() throws Exception {
        ScanRequest request = ScanRequest.of(ScanProfile.byId(ScanProfile.QUICK), "192.168.1.0/24",
                ScanEngineKind.BUILT_IN, ScanTiming.POLITE);
        ScanJob job = services.scans().start(request, new ScanListener() { });
        waitUntil(() -> view.session() != null && job.id().equals(view.session().jobId()));
        assertEquals(ScanSession.Origin.ATTACHED, fx(() -> view.session().origin()));
        advance(Duration.ofSeconds(4));
        waitUntil(() -> view.session().hostCount() > 0);

        FxToolkit.run(() -> shell.show(ViewIds.DASHBOARD));
        advance(Duration.ofSeconds(2));
        FxToolkit.run(() -> shell.show(ViewIds.SCANNER));
        waitUntil(() -> view.running());
        assertEquals(job.id(), fx(() -> view.session().jobId()));
        advance(Duration.ofSeconds(10));
        waitUntil(() -> !view.running());
        assertEquals(ScanState.COMPLETED, fx(() -> view.session().state()));
        assertEquals(job.result().get().hosts().size(), fx(() -> view.session().hostCount()));
    }

    @Test
    void aScanStartedBeforeTheScreenExistedIsJoinedWhenShown() throws Exception {
        FxToolkit.run(() -> shell.show(ViewIds.DASHBOARD));
        FxToolkit.run(shell::dispose);
        shell = FxToolkit.call(() -> {
            MainShell created = new MainShell(app, Clock.systemUTC(), List.of(stub(ViewIds.DASHBOARD),
                    new Screen(ViewIds.SCANNER, "Scanner", Icon.CROSSHAIR, ScannerView::new)));
            new Scene(created.node(), 1100, 700);
            created.start(ViewIds.DASHBOARD);
            return created;
        });
        services.scans().start(ScanRequest.of(ScanProfile.byId(ScanProfile.QUICK), "192.168.1.0/24",
                ScanEngineKind.BUILT_IN, ScanTiming.POLITE), new ScanListener() { });
        advance(Duration.ofSeconds(3));
        FxToolkit.run(() -> shell.show(ViewIds.SCANNER));
        view = fx(() -> (ScannerView) shell.view(ViewIds.SCANNER).orElseThrow());
        waitUntil(() -> view.session() != null);
        assertTrue(fx(() -> view.session().joinedLate()));
        advance(Duration.ofSeconds(12));
        waitUntil(() -> !view.running() && view.session().hostCount() > 0);
    }

    @Test
    void showScanOpensAStoredResultAndScanTargetsFillsTheTarget() {
        long id = services.history().scans("", 1, 0).getFirst().id();
        FxToolkit.run(() -> shell.show(ViewIds.SCANNER, new NavRequest.ShowScan(id)));
        waitUntil(() -> view.session() != null && view.session().compare() == ScanSession.Compare.READY);
        assertEquals(ScanSession.Origin.STORED, fx(() -> view.session().origin()));
        assertEquals(id, (long) fx(() -> view.session().scanId()));
        assertTrue(fx(() -> view.session().hostCount()) > 0);
        assertNotNull(fx(() -> view.devices().selected()));
        FxToolkit.run(() -> view.compareToggle().setSelected(true));
        assertTrue(fx(() -> view.devices().rows().stream().anyMatch(r -> r.mark() != ScanSession.Mark.NONE)));

        FxToolkit.run(() -> shell.show(ViewIds.SCANNER, new NavRequest.ScanTargets("192.168.1.42")));
        assertEquals("192.168.1.42", fx(() -> view.form().target().getText()));
    }

    @Test
    void handOffsNavigateWithTheDevice() {
        startAndFinish();
        String address = fx(() -> view.devices().selected());
        Node detail = fx(() -> view.detail().node());
        FxToolkit.run(() -> button(detail, "Open in Terminal").orElseThrow().fire());
        FxToolkit.run(() -> shell.show(ViewIds.SCANNER));
        FxToolkit.run(() -> button(detail, "Show on map").orElseThrow().fire());
        FxToolkit.run(() -> shell.show(ViewIds.SCANNER));
        FxToolkit.run(() -> button(detail, "Filter capture").orElseThrow().fire());
        FxToolkit.run(() -> shell.show(ViewIds.SCANNER));
        assertTrue(navigation.stream().anyMatch(n -> n.startsWith("terminal:TerminalForDevice[address=" + address)));
        assertTrue(navigation.contains("topology:" + new NavRequest.ShowDevice(address)));
        assertTrue(navigation.contains("capture:" + new NavRequest.CaptureHost(address)));
        FxToolkit.run(() -> button(detail, "Scan this device").orElseThrow().fire());
        assertEquals(address, fx(() -> view.form().target().getText()));
    }

    @Test
    void anUnavailableNmapIsDisabledAndSaysWhy() {
        scans.nmap = Availability.missing("Nmap is not installed", "TerraScope did not find nmap.exe.",
                "Install it from nmap.org, or set its path in Settings, Engines.");
        FxToolkit.run(shell::dispose);
        shell = FxToolkit.call(() -> {
            MainShell created = new MainShell(app, Clock.systemUTC(), List.of(
                    new Screen(ViewIds.SCANNER, "Scanner", Icon.CROSSHAIR, ScannerView::new)));
            new Scene(created.node(), 1440, 900);
            created.start(ViewIds.SCANNER);
            return created;
        });
        view = fx(() -> (ScannerView) shell.view(ViewIds.SCANNER).orElseThrow());
        waitUntil(() -> view.form().nmapAvailability() != null);
        assertTrue(fx(() -> view.form().engine().segments().get(1).isDisabled()));
        assertEquals(ScanEngineKind.BUILT_IN, fx(() -> view.form().engine().getValue()));
    }

    @Test
    void exportWritesTheFileOrSaysWhyNot() throws Exception {
        Path file = home.resolve("scan.csv");
        ScannerView.write(file, "a,b\r\n");
        assertEquals("a,b\r\n", Files.readString(file));
        Path folder = Files.createDirectories(home.resolve("folder"));
        TerraScopeException problem = assertThrows(TerraScopeException.class, () -> ScannerView.write(folder, "x"));
        assertTrue(problem.getMessage().contains("folder"));
        assertFalse(problem.advice().isBlank());
    }

    @Test
    void disposeStopsListeningWhileAScanRuns() {
        FxToolkit.run(view::startScan);
        waitUntil(() -> view.session() != null);
        FxToolkit.run(view::dispose);
        advance(Duration.ofSeconds(14));
        assertTrue(fx(() -> view.session().running()), "a disposed screen no longer follows the job");
        assertTrue(services.scans().running().isEmpty(), "the job itself finished");
    }

    /** The sample scan service, with a start that can fail on purpose and a chosen nmap availability. */
    private static final class FakeScans implements ScanService {
        private final ScanService real;
        volatile ScanException failNext;
        volatile Availability nmap;

        FakeScans(ScanService real) {
            this.real = real;
        }

        @Override
        public Availability availability(ScanEngineKind engine) {
            return engine == ScanEngineKind.NMAP && nmap != null ? nmap : real.availability(engine);
        }

        @Override
        public List<ScanProfile> profiles() {
            return real.profiles();
        }

        @Override
        public ScanPlan plan(ScanRequest request) throws InvalidSpecException {
            return real.plan(request);
        }

        @Override
        public ScanJob start(ScanRequest request, ScanListener listener) throws InvalidSpecException, ScanException {
            ScanException failure = failNext;
            if (failure != null) {
                failNext = null;
                throw failure;
            }
            return real.start(request, listener);
        }

        @Override
        public Optional<ScanJob> running() {
            return real.running();
        }
    }
}
