package com.terrascope.ui.dashboard;

import com.terrascope.core.AppContext;
import com.terrascope.dev.FxToolkit;
import com.terrascope.model.insights.Period;
import com.terrascope.ui.auth.HomeTestSupport;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Motion;
import com.terrascope.ui.kit.StatePane;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.Screen;
import com.terrascope.ui.shell.ViewIds;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DashboardViewTest {

    @TempDir
    Path home;

    private AppContext app;
    private MainShell shell;

    @BeforeAll
    static void toolkit() {
        FxToolkit.start();
        Motion.setAnimationsEnabled(false);
    }

    @AfterEach
    void tearDown() {
        if (shell != null) {
            FxToolkit.run(shell::dispose);
        }
        if (app != null) {
            app.close();
        }
    }

    private DashboardView open() {
        List<Screen> screens = List.of(
                new Screen(ViewIds.DASHBOARD, "Dashboard", Icon.GRID, DashboardView::new),
                new Screen(ViewIds.HISTORY, "History & Devices", Icon.CLOCK, ui -> new Blank(ViewIds.HISTORY, new javafx.scene.layout.Region())),
                new Screen(ViewIds.TOPOLOGY, "Topology", Icon.SHARE_2, ui -> new Blank(ViewIds.TOPOLOGY, new javafx.scene.layout.Region())),
                new Screen(ViewIds.SCANNER, "Scanner", Icon.CROSSHAIR, ui -> new Blank(ViewIds.SCANNER, new javafx.scene.layout.Region())));
        shell = HomeTestSupport.shell(app, screens, ViewIds.DASHBOARD);
        DashboardView view = FxToolkit.call(() -> (DashboardView) shell.view(ViewIds.DASHBOARD).orElseThrow());
        HomeTestSupport.waitFor(app, view::everLoaded);
        return view;
    }

    @Test
    void populatedAccountFillsTheStripAndTheCards() {
        app = HomeTestSupport.sample(home, true);
        DashboardView view = open();
        assertFalse(FxToolkit.call(() -> view.loaded().firstRun()));
        assertSame(view.cards(), FxToolkit.call(() -> view.body().getContent()));
        assertNotEquals("0", FxToolkit.call(() -> view.tiles().getFirst().value()));
        HomeTestSupport.waitFor(app, () -> view.mapCard().body().getState() == StatePane.State.CONTENT);
    }

    @Test
    void periodChangeReloads() {
        app = HomeTestSupport.sample(home, true);
        DashboardView view = open();
        FxToolkit.run(() -> view.period().setValue(Period.ALL_TIME));
        HomeTestSupport.waitFor(app, () -> view.loaded().summary().period() == Period.ALL_TIME);
    }

    @Test
    void newAccountShowsStartHereWithZeros() throws Exception {
        app = HomeTestSupport.sample(home, false);
        HomeTestSupport.signInNewUser(app, "sam", true);
        DashboardView view = open();
        assertTrue(FxToolkit.call(() -> view.loaded().firstRun()));
        assertSame(view.startHereCard(), FxToolkit.call(() -> view.body().getContent()));
        assertEquals("0", FxToolkit.call(() -> view.tiles().getFirst().value()));
    }

    @Test
    void deletingTheRecordsReloadsIntoFirstRun() throws Exception {
        app = HomeTestSupport.sample(home, true);
        DashboardView view = open();
        app.accounts().deleteRecordedData("terrascope-demo".toCharArray());
        HomeTestSupport.waitFor(app, () -> view.loaded().firstRun());
        assertSame(view.startHereCard(), FxToolkit.call(() -> view.body().getContent()));
    }

    @Test
    void mapCardOpensTopology() {
        app = HomeTestSupport.sample(home, true);
        DashboardView view = open();
        FxToolkit.run(() -> view.mapCard().fireEvent(new javafx.scene.input.KeyEvent(
                javafx.scene.input.KeyEvent.KEY_PRESSED, "", "", javafx.scene.input.KeyCode.ENTER,
                false, false, false, false)));
        assertEquals(ViewIds.TOPOLOGY, FxToolkit.call(shell::current));
    }

    /** A screen that shows nothing. */
    private record Blank(String id, javafx.scene.layout.Region node) implements com.terrascope.ui.shell.View {
        @Override
        public String title() {
            return id;
        }
    }
}
