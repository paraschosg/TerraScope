package com.terrascope.ui.system;

import com.terrascope.core.AppContext;
import com.terrascope.demo.SampleTime;
import com.terrascope.dev.FxToolkit;
import com.terrascope.model.system.SystemSection;
import com.terrascope.service.SystemInfoService;
import com.terrascope.ui.history.ScreenFixture;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.StatePane;
import com.terrascope.ui.shell.Command;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.Screen;
import com.terrascope.ui.shell.ViewIds;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SystemViewTest {

    @TempDir
    Path home;

    private ScreenFixture f;
    private SystemView view;

    @BeforeEach
    void setUp() {
        f = new ScreenFixture(home);
        view = show(f.ui.app());
        f.await(view::loaded);
    }

    @AfterEach
    void tearDown() {
        FxToolkit.run(() -> {
            view.onHidden();
            view.dispose();
        });
        f.close();
    }

    private SystemView show(AppContext app) {
        return FxToolkit.call(() -> {
            MainShell shell = new MainShell(app, Clock.fixed(SampleTime.REFERENCE, ZoneOffset.UTC), List.of());
            SystemView v = new SystemView(shell.ui());
            v.onShown();
            return v;
        });
    }

    @Test
    void theReportFillsTilesSectionsAndDetail() {
        assertEquals(StatePane.State.CONTENT, FxToolkit.call(() -> view.body().getState()));
        assertEquals(10, (int) FxToolkit.call(() -> view.sectionList().getItems().size()));
        assertEquals("DESK-PC", FxToolkit.call(() -> view.tileValue("computer")));
        assertEquals("Windows 11 Pro", FxToolkit.call(() -> view.tileValue("windows")));
        assertEquals("Core i7-1165G7", FxToolkit.call(() -> view.tileValue("processor")));
        assertEquals("32 GB", FxToolkit.call(() -> view.tileValue("memory")));
        assertEquals(Formats.duration(Duration.ofHours(54)), FxToolkit.call(() -> view.tileValue("uptime")));
        assertEquals(2, (int) FxToolkit.call(view::diskRowCount));
        assertEquals("Operating system", FxToolkit.call(view::detailTitle), "the first section is shown");
        assertTrue(FxToolkit.call(view::shownFields).contains("Edition: Windows 11 Pro"));
        assertEquals(SystemWords.READ_ONLY, FxToolkit.call(view::noteText));
        assertEquals(ViewIds.SYSTEM, view.id());
        assertEquals("System", view.title());
    }

    @Test
    void liveLoadReachesTheMeters() {
        f.await(() -> !view.cpuText().equals("—"));
        assertTrue(FxToolkit.call(view::cpuText).endsWith("%"));
        assertTrue(FxToolkit.call(view::memoryText).endsWith("%"));
    }

    @Test
    void selectingASectionShowsItsGroups() {
        FxToolkit.run(() -> view.select(SystemSection.Kind.NETWORK));
        assertEquals("Network adapters", FxToolkit.call(view::detailTitle));
        List<String> shown = FxToolkit.call(view::shownFields);
        assertTrue(shown.contains("IPv4 address: 192.168.1.42/24"), shown.toString());
        assertTrue(shown.contains("Status: Cable unplugged or not connected"));
    }

    @Test
    void identifiersAreHiddenUntilAsked() {
        FxToolkit.run(() -> view.select(SystemSection.Kind.COMPUTER));
        List<String> hidden = FxToolkit.call(view::shownFields);
        assertTrue(hidden.contains("System UUID: ••••••••"), hidden.toString());
        assertFalse(hidden.stream().anyMatch(line -> line.contains("3F2A8C10")));
        FxToolkit.run(() -> view.showIdentifiers(true));
        assertTrue(FxToolkit.call(view::shownFields).contains("System UUID: 3F2A8C10-7D4E-11EF-9B3A-00E04C681AF3"));
    }

    @Test
    void searchFindsFactsAcrossSectionsAndEscapeClearsIt() {
        FxToolkit.run(() -> view.search("ddr4"));
        assertEquals("3 matches", FxToolkit.call(view::detailTitle), "the memory overview and both modules");
        assertTrue(FxToolkit.call(view::shownFields).stream().allMatch(line -> line.equals("Type: DDR4")));

        FxToolkit.run(() -> view.search("serial"));
        assertEquals("4 matches", FxToolkit.call(view::detailTitle), "labels match even when the value is hidden");
        FxToolkit.run(() -> view.search("S5GXNX0T"));
        assertEquals("No matches", FxToolkit.call(view::detailTitle), "hidden values are not searched");
        FxToolkit.run(() -> view.showIdentifiers(true));
        assertEquals("1 match", FxToolkit.call(view::detailTitle));

        assertTrue(FxToolkit.call(() -> view.handle(Command.CLOSE)));
        assertEquals("Operating system", FxToolkit.call(view::detailTitle));
        assertFalse(FxToolkit.call(() -> view.handle(Command.CLOSE)));
    }

    @Test
    void aMissingServiceShowsAnErrorWithTryAgain() {
        AppContext app = f.app;
        AppContext without = AppContext.builder(app.paths(), app.events()).demo(true)
                .accounts(app.accounts()).settings(app.settings()).scans(app.scans()).network(app.network())
                .captures(app.captures()).history(app.history()).inventory(app.inventory())
                .insights(app.insights()).terminals(app.terminals())
                .systemInfo(SystemInfoService.absent()).build();
        SystemView failing = show(without);
        try {
            f.await(() -> failing.body().getState() == StatePane.State.ERROR);
            assertFalse(FxToolkit.call(failing::loaded));
        } finally {
            FxToolkit.run(failing::dispose);
        }
    }

    @Test
    void theScreenIsInTheSidebar() {
        Screen system = Screen.ALL.stream().filter(s -> s.id().equals(ViewIds.SYSTEM)).findFirst().orElseThrow();
        assertEquals("System", system.label());
        assertEquals(10, Screen.ALL.size());
        assertEquals(ViewIds.ACCOUNT, Screen.ALL.getLast().id(), "Account & Settings stays last (Ctrl+0)");
    }
}
