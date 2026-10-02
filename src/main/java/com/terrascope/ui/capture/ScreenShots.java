package com.terrascope.ui.capture;

import com.terrascope.core.AppContext;
import com.terrascope.dev.Shot;
import com.terrascope.dev.ShotContext;
import com.terrascope.dev.Shots;
import com.terrascope.model.Availability;
import com.terrascope.model.capture.CaptureInterface;
import com.terrascope.model.capture.CaptureOptions;
import com.terrascope.model.capture.FilterField;
import com.terrascope.model.capture.FilterProblem;
import com.terrascope.model.capture.InterfaceActivity;
import com.terrascope.model.capture.PacketField;
import com.terrascope.model.capture.PacketSummary;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.service.CaptureException;
import com.terrascope.service.CaptureListener;
import com.terrascope.service.CaptureService;
import com.terrascope.service.CaptureSession;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.Screen;
import com.terrascope.ui.shell.UiContext;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Snapshot shots of the capture screen ({@code capture-*}). */
public final class ScreenShots {

    private static final Duration WAIT = Duration.ofSeconds(30);

    private ScreenShots() {
    }

    public static void register() {
        Shots.register("capture-start", 1440, 900, new ViewShot() {
            @Override
            void prepare(ShotContext c, CaptureView view) {
                c.waitUntil(view::setupLoaded, WAIT);
                c.advance(Duration.ofSeconds(4));
            }
        });
        Shots.register("capture-live", 1440, 900, new ViewShot() {
            @Override
            void prepare(ShotContext c, CaptureView view) {
                capture(c, view, 5);
                selectWithField(c, view, ScreenShots::tlsHello, ScreenShots::tlsField);
                c.pause(Duration.ofMillis(1100));
            }
        });
        Shots.register("capture-problem", 1440, 900, new ViewShot() {
            @Override
            void prepare(ShotContext c, CaptureView view) {
                capture(c, view, 8);
                select(c, view, PacketSummary::problem);
                c.pause(Duration.ofMillis(1100));
            }
        });
        Shots.register("capture-filter-invalid", 1440, 900, new ViewShot() {
            @Override
            void prepare(ShotContext c, CaptureView view) {
                capture(c, view, 5);
                c.fx(() -> {
                    view.typeDisplayFilter("ip.addr == 192.168.1.42 && tcp.port ==");
                    return null;
                });
                c.pause(Duration.ofMillis(1100));
            }
        });
        Shots.register("capture-statistics", 1440, 900, new ViewShot() {
            @Override
            void prepare(ShotContext c, CaptureView view) {
                c.waitUntil(view::setupLoaded, WAIT);
                c.fx(() -> {
                    view.openStatistics(StatisticsPanel.Tab.TRAFFIC);
                    return null;
                });
                capture(c, view, 6);
                c.waitUntil(view::statisticsLoaded, WAIT);
                c.pause(Duration.ofMillis(1100));
                c.waitUntil(view::statisticsLoaded, WAIT);
            }
        });
        Shots.register("capture-protocols", 1440, 900, new ViewShot() {
            @Override
            void prepare(ShotContext c, CaptureView view) {
                capture(c, view, 6);
                c.fx(() -> {
                    view.openStatistics(StatisticsPanel.Tab.PROTOCOLS);
                    return null;
                });
                c.waitUntil(view::statisticsLoaded, WAIT);
                c.pause(Duration.ofMillis(1100));
            }
        });
        Shots.register("capture-follow-stream", 1440, 900, new ViewShot() {
            @Override
            void prepare(ShotContext c, CaptureView view) {
                capture(c, view, 5);
                select(c, view, s -> s.protocol() == ProtocolKind.HTTP);
                c.fx(() -> {
                    view.followStreamNow();
                    return null;
                });
                c.waitUntil(view::streamShowing, WAIT);
                c.pause(Duration.ofMillis(1100));
            }
        });
        Shots.register("capture-file", 1440, 900, new ViewShot() {
            @Override
            void prepare(ShotContext c, CaptureView view) {
                c.waitUntil(view::setupLoaded, WAIT);
                c.fx(() -> {
                    view.openNow(Path.of("sample-office.pcap"));
                    return null;
                });
                c.waitUntil(view::hasSession, WAIT);
                c.advance(Duration.ofMillis(200));
                c.waitUntil(() -> view.sessionStopped() && view.rowCount() > 0, WAIT);
                c.fx(() -> {
                    view.typeDisplayFilter("dns");
                    view.filterBar().field().fireEvent(new javafx.event.ActionEvent());
                    return null;
                });
                c.waitUntil(() -> "dns".equals(view.appliedFilter()) && view.rowCount() > 0, WAIT);
                select(c, view, s -> s.protocol() == ProtocolKind.DNS);
            }
        });
        Shots.register("capture-no-driver", 1440, 900, new Shot() {
            @Override
            public Node build(ShotContext c) {
                return c.shell(ViewIds.CAPTURE, withoutDriver(c.app())).node();
            }

            @Override
            public void prepare(ShotContext c) {
                c.settle();
                c.pause(Duration.ofMillis(300));
            }
        });
        Shots.register("capture-compact", 1100, 700, new ViewShot() {
            @Override
            void prepare(ShotContext c, CaptureView view) {
                capture(c, view, 5);
                selectWithField(c, view, ScreenShots::tlsHello, ScreenShots::tlsField);
                c.pause(Duration.ofMillis(1100));
            }
        });
    }

    // Steps -------------------------------------------------------------------------------------------

    private static void capture(ShotContext c, CaptureView view, int seconds) {
        c.waitUntil(view::setupLoaded, WAIT);
        c.fx(() -> {
            view.startNow();
            return null;
        });
        c.waitUntil(view::capturing, WAIT);
        c.advance(Duration.ofSeconds(seconds));
        c.waitUntil(() -> view.rowCount() > 0, WAIT);
        c.pause(Duration.ofMillis(150));
    }

    private static void select(ShotContext c, CaptureView view, Predicate<PacketSummary> test) {
        boolean found = c.fx(() -> view.selectFirst(test));
        if (!found) {
            throw new IllegalStateException("No packet to select in the sample capture");
        }
        c.waitUntil(view::detailShown, WAIT);
    }

    private static void selectWithField(ShotContext c, CaptureView view, Predicate<PacketSummary> packet,
                                        Predicate<PacketField> field) {
        select(c, view, packet);
        c.fx(() -> view.selectField(field));
        c.settle();
    }

    private static boolean tlsHello(PacketSummary s) {
        return s.protocol() == ProtocolKind.TLS && s.info().contains("Hello");
    }

    private static boolean tlsField(PacketField f) {
        return f.filterKey() != null && f.filterKey().startsWith("tls.") && f.length() > 2;
    }

    /** A shot of the shell on the capture screen that hands the view to {@code prepare}. */
    private abstract static class ViewShot implements Shot {
        private CaptureView view;

        @Override
        public Node build(ShotContext c) {
            MainShell shell = c.shell(ViewIds.CAPTURE);
            view = (CaptureView) shell.view(ViewIds.CAPTURE).orElseThrow();
            return shell.node();
        }

        @Override
        public void prepare(ShotContext c) throws Exception {
            prepare(c, view);
        }

        abstract void prepare(ShotContext c, CaptureView view) throws Exception;
    }

    // Driver missing ------------------------------------------------------------------------------

    private static List<Screen> withoutDriver(AppContext app) {
        AppContext copy = AppContext.builder(app.paths(), app.events()).demo(app.demo())
                .accounts(app.accounts()).settings(app.settings()).scans(app.scans()).network(app.network())
                .captures(new NoDriver(app.captures())).history(app.history()).inventory(app.inventory())
                .insights(app.insights()).terminals(app.terminals()).build();
        List<Screen> screens = new ArrayList<>();
        for (Screen screen : Screen.ALL) {
            if (screen.id().equals(ViewIds.CAPTURE)) {
                screens.add(new Screen(screen.id(), screen.label(), screen.icon(),
                        ui -> new CaptureView(new UiContext(copy, ui.navigator(), ui.toasts(), ui.dialogs()))));
            } else {
                screens.add(screen);
            }
        }
        return screens;
    }

    /** The sample capture service as it is on a computer without Npcap: files open, live capture does not. */
    private record NoDriver(CaptureService files) implements CaptureService {

        @Override
        public Availability availability() {
            return Availability.missing("Npcap is not installed",
                    "TerraScope could not load the Npcap capture driver.",
                    "Install Npcap from npcap.com, then choose Check again.");
        }

        @Override
        public List<CaptureInterface> interfaces() throws CaptureException {
            throw missing();
        }

        @Override
        public AutoCloseable watchActivity(Consumer<List<InterfaceActivity>> listener) throws CaptureException {
            throw missing();
        }

        @Override
        public Optional<FilterProblem> checkCaptureFilter(String captureFilter) {
            return files.checkCaptureFilter(captureFilter);
        }

        @Override
        public Optional<FilterProblem> checkDisplayFilter(String displayFilter) {
            return files.checkDisplayFilter(displayFilter);
        }

        @Override
        public List<FilterField> displayFilterFields() {
            return files.displayFilterFields();
        }

        @Override
        public String hostFilter(String address) {
            return files.hostFilter(address);
        }

        @Override
        public CaptureSession start(CaptureOptions options, CaptureListener listener) throws CaptureException {
            throw missing();
        }

        @Override
        public CaptureSession open(Path file, CaptureListener listener) throws CaptureException {
            return files.open(file, listener);
        }

        private static CaptureException missing() {
            return new CaptureException(CaptureException.Kind.DRIVER_MISSING, "Packet capture needs Npcap.",
                    "Install Npcap, then choose Check again.");
        }
    }
}
