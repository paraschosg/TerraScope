package com.terrascope.ui.nearby;

import com.terrascope.dev.Shot;
import com.terrascope.dev.ShotContext;
import com.terrascope.dev.Shots;
import com.terrascope.model.Availability;
import com.terrascope.model.wifi.WifiAdapter;
import com.terrascope.model.wifi.WifiSurvey;
import com.terrascope.service.WirelessException;
import com.terrascope.service.WirelessService;
import com.terrascope.ui.history.ShotSupport;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Snapshot shots of the Nearby networks screen (DESIGN §F9). */
public final class ScreenShots {

    private static final Duration WAIT = Duration.ofSeconds(20);

    private ScreenShots() {
    }

    public static void register() {
        Shots.register("nearby-populated", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.NEARBY).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
            }
        });
        Shots.register("nearby-network", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.NEARBY).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
                c.fx(() -> {
                    NearbyView view = view(c);
                    String id = view.model().entries().stream().filter(e -> e.network().ssid().equals("NOVA_7731"))
                            .findFirst().orElseThrow().id();
                    String home = view.model().entries().stream().filter(e -> e.network().connected())
                            .findFirst().orElseThrow().id();
                    view.toggleExpanded(home);
                    view.select(id);
                    return null;
                });
                c.pause(Duration.ofMillis(500));
            }
        });
        Shots.register("nearby-eviltwin", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.NEARBY).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
                c.fx(() -> {
                    NearbyView view = view(c);
                    String id = view.model().entries().stream()
                            .filter(e -> e.network().ssid().equals("Vodafone-A1B2"))
                            .findFirst().orElseThrow().id();
                    view.toggleExpanded(id);
                    view.select(id);
                    return null;
                });
                c.pause(Duration.ofMillis(500));
            }
        });
        Shots.register("nearby-signal", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.NEARBY).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
                c.fx(() -> {
                    NearbyView view = view(c);
                    String home = view.model().entries().stream().filter(e -> e.network().connected())
                            .findFirst().orElseThrow().id();
                    view.select(home);
                    SignalActivityPane pane = view.signalPane();
                    pane.start();
                    java.time.Instant at = java.time.Instant.parse("2026-09-30T08:41:00Z");
                    int[] dbms = {-51, -52, -50, -55, -49, -58, -48, -56, -52, -60, -47, -57, -51, -54, -50, -53,
                            -49, -55, -52, -51};
                    for (int i = 0; i < dbms.length; i++) {
                        pane.sample(at.plusSeconds(i), dbms[i]);
                    }
                    return null;
                });
                c.pause(Duration.ofMillis(500));
            }
        });
        Shots.register("nearby-5ghz", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.NEARBY).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
                c.fx(() -> {
                    view(c).bandControl().setValue(com.terrascope.model.wifi.WifiBand.GHZ_5);
                    return null;
                });
                c.pause(Duration.ofMillis(300));
            }
        });
        Shots.register("nearby-small", 1100, 700, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.NEARBY).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
                c.fx(() -> {
                    NearbyView view = view(c);
                    view.select(view.model().entries().stream().filter(e -> e.network().ssid().equals("Papadakis"))
                            .findFirst().orElseThrow().id());
                    return null;
                });
                c.pause(Duration.ofMillis(500));
            }
        });
        Shots.register("nearby-unavailable", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.NEARBY, b -> b.wireless(radioOff())).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
            }
        });
        Shots.register("nearby-location", 1100, 700, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.NEARBY, b -> b.wireless(locationBlocked())).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
            }
        });
        Shots.register("nearby-loading", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.NEARBY, b -> b.wireless(slow(c, c.app().wireless()))).node();
            }

            public void prepare(ShotContext c) {
                c.pause(Duration.ofMillis(500));
            }
        });
    }

    /** A Wi-Fi adapter whose radio is switched off. */
    static WirelessService radioOff() {
        return new WirelessService() {
            public Availability availability() {
                return Availability.missing("Wi-Fi is off", "Wi-Fi is turned off.",
                        "Turn Wi-Fi on (and flight mode off) in the quick settings, then rescan.");
            }

            public List<WifiAdapter> adapters() {
                return List.of(new WifiAdapter("x", "Wi-Fi", "Sample adapter", false, false, ""));
            }

            public WifiSurvey survey() throws WirelessException {
                throw new WirelessException(WirelessException.Kind.RADIO_OFF, "Wi-Fi is turned off.", "");
            }
        };
    }

    /** Windows withholds the results because location access is off. */
    static WirelessService locationBlocked() {
        return new WirelessService() {
            public Availability availability() {
                return Availability.ready("Wi-Fi · Not connected");
            }

            public List<WifiAdapter> adapters() {
                return List.of(new WifiAdapter("x", "Wi-Fi", "Sample adapter", true, false, ""));
            }

            public WifiSurvey survey() throws WirelessException {
                throw new WirelessException(WirelessException.Kind.LOCATION_BLOCKED,
                        "Windows withholds the list of nearby networks.",
                        "Windows hides nearby networks from apps without location access. Open Settings › "
                                + "Privacy & security › Location, turn on Location services and \"Let desktop apps "
                                + "access your location\", then rescan.");
            }
        };
    }

    private static WirelessService slow(ShotContext c, WirelessService base) {
        CountDownLatch done = new CountDownLatch(1);
        c.onClose(done::countDown);
        return new WirelessService() {
            public Availability availability() {
                return base.availability();
            }

            public List<WifiAdapter> adapters() throws WirelessException {
                return base.adapters();
            }

            public WifiSurvey survey() throws WirelessException, InterruptedException {
                done.await(20, TimeUnit.SECONDS);
                return base.survey();
            }
        };
    }

    private static NearbyView view(ShotContext c) {
        MainShell shell = ShotSupport.last();
        return c.fx(() -> (NearbyView) shell.view(ViewIds.NEARBY).orElseThrow());
    }

    private static void waitLoaded(ShotContext c) {
        c.waitUntil(() -> view(c).loaded(), WAIT);
        c.pause(Duration.ofMillis(400));
    }
}
