package com.terrascope.ui.scan;

import com.terrascope.dev.Shot;
import com.terrascope.dev.ShotContext;
import com.terrascope.dev.Shots;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.NavRequest;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

import java.time.Duration;

/** Snapshot shots of the scanner screen (DESIGN §F3): {@code tools/snap.sh scanner}. */
public final class ScreenShots {

    private static final Duration WAIT = Duration.ofSeconds(20);
    private static final String SUBNET = "192.168.1.0/24";

    private ScreenShots() {
    }

    public static void register() {
        Shots.register("scanner-ready", 1440, 900, new ScannerShot() {
            @Override
            void moment(ShotContext c) {
                c.waitUntil(() -> view.form().planText().startsWith("Standard"), WAIT);
            }
        });
        Shots.register("scanner-scanning", 1440, 900, new ScannerShot() {
            @Override
            void moment(ShotContext c) throws Exception {
                c.waitUntil(() -> view.form().planText().startsWith("Standard"), WAIT);
                // Off screen the radar gets no frames, so its clock is moved along with sample time:
                // the sweep turns, earlier marks have grown and the latest ones are still growing.
                c.startSampleScan(SUBNET);
                double sceneTime = 0;
                for (int step = 0; step < 9; step++) {
                    c.advance(Duration.ofMillis(460));
                    sceneTime += 0.46;
                    advanceRadar(c, sceneTime);
                }
                c.advance(Duration.ofMillis(160));
                advanceRadar(c, sceneTime + 0.2);
                c.pause(Duration.ofMillis(1200));
            }
        });
        for (HostDetail.Page page : HostDetail.Page.values()) {
            String name = "scanner-done-" + page.name().toLowerCase(java.util.Locale.ROOT);
            Shots.register(name, 1440, 900, finished(page, "192.168.1.1", false));
        }
        Shots.register("scanner-compare", 1440, 900, new ScannerShot() {
            @Override
            void moment(ShotContext c) {
                long id = c.app().history().scans("", 1, 0).getFirst().id();
                c.fx(() -> {
                    shell.show(ViewIds.SCANNER, new NavRequest.ShowScan(id));
                    return null;
                });
                c.waitUntil(() -> view.session() != null
                        && view.session().compare() == ScanSession.Compare.READY, WAIT);
                c.fx(() -> {
                    view.compareToggle().setSelected(true);
                    String changed = view.session().addresses(true).stream()
                            .filter(a -> view.session().mark(a) == ScanSession.Mark.CHANGED).findFirst()
                            .orElse(view.session().hosts().getFirst().address());
                    view.devices().select(changed);
                    view.devices().node().scrollTo(Math.max(0, view.devices().indexOf(changed) - 3));
                    view.detail().select(HostDetail.Page.CHANGES);
                    return null;
                });
                c.pause(Duration.ofMillis(300));
            }
        });
        Shots.register("scanner-compact", 1100, 700, finished(HostDetail.Page.PORTS, "192.168.1.10", false));
        Shots.register("scanner-nmap-failed", 1440, 900, new ScannerShot() {
            @Override
            void moment(ShotContext c) {
                c.fx(() -> {
                    view.form().selectProfile(ScanProfile.DEEP);
                    view.form().engine().setValue(ScanEngineKind.NMAP);
                    view.form().setTarget(SUBNET);
                    return null;
                });
                c.waitUntil(() -> view.form().planText().startsWith("Deep"), WAIT);
                c.fx(() -> {
                    view.startScan();
                    return null;
                });
                c.waitUntil(() -> view.session() != null, WAIT);
                c.advance(Duration.ofSeconds(3));
                c.waitUntil(() -> !view.running(), WAIT);
            }
        });
        Shots.register("scanner-public-target", 1440, 900, new ScannerShot() {
            @Override
            void moment(ShotContext c) {
                c.waitUntil(() -> view.form().planText().startsWith("Standard"), WAIT);
                c.fx(() -> {
                    view.form().setTarget("203.0.113.10");
                    view.startScan();
                    return null;
                });
                c.waitUntil(view::confirmShowing, WAIT);
            }
        });
        Shots.register("scanner-invalid-target", 1440, 900, new ScannerShot() {
            @Override
            void moment(ShotContext c) {
                c.waitUntil(() -> view.form().planText().startsWith("Standard"), WAIT);
                c.fx(() -> {
                    view.form().setTarget("192.168.1.300");
                    return null;
                });
                c.waitUntil(() -> !view.form().targetMessage().isEmpty(), WAIT);
            }
        });
        Shots.register("scanner-stored", 1440, 900, new ScannerShot() {
            @Override
            void moment(ShotContext c) {
                long id = c.app().history().scans("", 1, 0).getFirst().id();
                c.fx(() -> {
                    shell.show(ViewIds.SCANNER, new NavRequest.ShowScan(id));
                    return null;
                });
                c.waitUntil(() -> view.session() != null
                        && view.session().compare() != ScanSession.Compare.WAITING, WAIT);
            }
        });
        Shots.register("scanner-custom", 1100, 700, new ScannerShot() {
            @Override
            void moment(ShotContext c) {
                c.fx(() -> {
                    view.form().selectProfile(ScanProfile.CUSTOM);
                    view.form().engine().setValue(ScanEngineKind.NMAP);
                    view.form().nmapArgs().setText("--reason -oX out.xml");
                    return null;
                });
                c.waitUntil(() -> !view.form().fieldMessage(
                        com.terrascope.service.InvalidSpecException.Field.NMAP_ARGUMENTS).isEmpty(), WAIT);
            }
        });
    }

    /** A finished standard scan of the sample network, one device selected on one tab. */
    private static Shot finished(HostDetail.Page page, String address, boolean compare) {
        return new ScannerShot() {
            @Override
            void moment(ShotContext c) {
                c.waitUntil(() -> view.form().planText().startsWith("Standard"), WAIT);
                c.fx(() -> {
                    view.startScan();
                    return null;
                });
                c.waitUntil(() -> view.session() != null, WAIT);
                c.advance(Duration.ofSeconds(14));
                c.waitUntil(() -> view.session().compare() == ScanSession.Compare.READY, WAIT);
                c.fx(() -> {
                    String wanted = address;
                    if (wanted == null) {
                        wanted = view.session().hosts().stream().map(h -> h.address())
                                .filter(a -> view.session().changeCount(a) > 0).findFirst()
                                .orElse(view.session().hosts().getFirst().address());
                    }
                    if (compare) {
                        view.compareToggle().setSelected(true);
                    }
                    view.devices().select(wanted);
                    view.detail().select(page);
                    return null;
                });
                c.pause(Duration.ofMillis(300));
            }
        };
    }

    /** Builds the shell on the scanner and keeps the view for {@link #moment}. */
    private abstract static class ScannerShot implements Shot {
        MainShell shell;
        ScannerView view;

        @Override
        public Node build(ShotContext c) {
            shell = c.shell(ViewIds.SCANNER);
            view = (ScannerView) shell.view(ViewIds.SCANNER).orElseThrow();
            return shell.node();
        }

        @Override
        public void prepare(ShotContext c) throws Exception {
            moment(c);
        }

        abstract void moment(ShotContext c) throws Exception;

        /** Draws the radar at this scene time, as its timer would on screen. */
        void advanceRadar(ShotContext c, double seconds) {
            c.fx(() -> {
                view.radar().advanceTo(seconds);
                return null;
            });
        }
    }
}
