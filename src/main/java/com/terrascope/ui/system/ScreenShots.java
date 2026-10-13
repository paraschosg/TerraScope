package com.terrascope.ui.system;

import com.terrascope.dev.Shot;
import com.terrascope.dev.ShotContext;
import com.terrascope.dev.Shots;
import com.terrascope.model.system.DiskUsage;
import com.terrascope.model.system.SystemField;
import com.terrascope.model.system.SystemGroup;
import com.terrascope.model.system.SystemLoad;
import com.terrascope.model.system.SystemReport;
import com.terrascope.model.system.SystemSection;
import com.terrascope.model.system.SystemSummary;
import com.terrascope.service.SystemInfoService;
import com.terrascope.ui.history.ShotSupport;
import com.terrascope.ui.kit.StatePane;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

/** Snapshot shots of the System screen. */
public final class ScreenShots {

    private static final Duration WAIT = Duration.ofSeconds(20);

    private ScreenShots() {
    }

    public static void register() {
        loaded("system-overview", 1440, 900, view -> {
        });
        loaded("system-network", 1440, 900, view -> view.select(SystemSection.Kind.NETWORK));
        loaded("system-search", 1440, 900, view -> view.search("serial"));
        loaded("system-identifiers", 1440, 900, view -> {
            view.select(SystemSection.Kind.COMPUTER);
            view.showIdentifiers(true);
        });
        loaded("system-small", 1100, 700, view -> view.select(SystemSection.Kind.STORAGE));
        Shots.register("system-partial", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.SYSTEM, b -> b.systemInfo(partialService())).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
            }
        });
        Shots.register("system-failed", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.SYSTEM, b -> b.systemInfo(SystemInfoService.absent())).node();
            }

            public void prepare(ShotContext c) {
                c.waitUntil(() -> c.fx(() -> view(c).body().getState() == StatePane.State.ERROR), WAIT);
                c.pause(Duration.ofMillis(300));
            }
        });
    }

    private static void loaded(String name, int width, int height, Consumer<SystemView> then) {
        Shots.register(name, width, height, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.SYSTEM, b -> b).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
                c.fx(() -> {
                    then.accept(view(c));
                    return null;
                });
                c.pause(Duration.ofMillis(400));
            }
        });
    }

    private static SystemView view(ShotContext c) {
        MainShell shell = ShotSupport.last();
        return c.fx(() -> (SystemView) shell.view(ViewIds.SYSTEM).orElseThrow());
    }

    private static void waitLoaded(ShotContext c) {
        c.waitUntil(() -> c.fx(() -> view(c).loaded()), WAIT);
        c.pause(Duration.ofMillis(300));
    }

    /** What a report looks like when Windows Management Instrumentation did not answer. */
    private static SystemInfoService partialService() {
        return new SystemInfoService() {
            public SystemReport report() {
                List<DiskUsage> disks = List.of(new DiskUsage("C:", "", "NTFS", 511_000_000_000L, 80_000_000_000L));
                SystemSummary summary = new SystemSummary("DESK-PC", "Windows 11", "", "", "", 0, 8,
                        16L * 1024 * 1024 * 1024, Duration.ofHours(30), disks);
                List<SystemSection> sections = List.of(
                        new SystemSection(SystemSection.Kind.OPERATING_SYSTEM, List.of(new SystemGroup("", List.of(
                                SystemField.of("Edition", "Windows 11"), SystemField.of("Kernel version", "10.0"),
                                SystemField.of("Architecture", "amd64"))))),
                        new SystemSection(SystemSection.Kind.PROCESSOR, List.of(new SystemGroup("", List.of(
                                SystemField.of("Logical processors", "8"), SystemField.of("Architecture", "amd64"))))),
                        new SystemSection(SystemSection.Kind.STORAGE, List.of(new SystemGroup("C:", List.of(
                                SystemField.of("File system", "NTFS"), SystemField.of("Size", "476 GB"),
                                SystemField.of("Used", "401 GB (84 %)"), SystemField.of("Free", "74.5 GB"))))));
                return new SystemReport(Instant.now(), summary, sections,
                        "Windows Management Instrumentation did not answer within 30 seconds, so hardware details "
                                + "are missing. What the Java runtime knows is shown instead.");
            }

            public SystemLoad load() {
                return new SystemLoad(Instant.now(), 0.12, 9L * 1024 * 1024 * 1024, 16L * 1024 * 1024 * 1024);
            }
        };
    }
}
