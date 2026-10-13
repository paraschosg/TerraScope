package com.terrascope.ui.nearby;

import com.terrascope.core.AppContext;
import com.terrascope.dev.FxToolkit;
import com.terrascope.service.WirelessService;
import com.terrascope.ui.history.ScreenFixture;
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
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NearbyViewTest {

    @TempDir
    Path home;

    private ScreenFixture f;
    private NearbyView view;

    @BeforeEach
    void setUp() {
        f = new ScreenFixture(home);
        view = show(f.ui.app());
    }

    @AfterEach
    void tearDown() {
        FxToolkit.run(() -> {
            view.onHidden();
            view.dispose();
        });
        f.close();
    }

    private NearbyView show(AppContext app) {
        NearbyView created = FxToolkit.call(() -> {
            MainShell shell = new MainShell(app, Clock.fixed(com.terrascope.demo.SampleTime.REFERENCE,
                    java.time.ZoneOffset.UTC), List.of());
            NearbyView v = new NearbyView(shell.ui());
            v.onShown();
            return v;
        });
        f.await(created::loaded);
        return created;
    }

    @Test
    void theSurveyFillsTableChartAndMap() {
        int networks = FxToolkit.call(() -> view.model().entries().size());
        assertTrue(networks >= 10);
        assertEquals(networks, (int) FxToolkit.call(() -> view.table().getItems().size()));
        assertEquals(StatePane.State.CONTENT, FxToolkit.call(() -> view.body().getState()));
        assertEquals(networks + 1, (int) FxToolkit.call(() -> view.scene().picture().nodes().size()));
        assertEquals(13, (int) FxToolkit.call(() -> view.chart().rows().size()), "2.4 GHz shows channels 1-13");
        assertTrue(FxToolkit.call(view::recommendationText).startsWith("Your network is on channel 6"));
        assertTrue(FxToolkit.call(() -> view.availability().available()));
        assertEquals(ViewIds.NEARBY, view.id());
        assertEquals("Nearby networks", view.title());
    }

    @Test
    void selectingOpensTheDrawerAndEscapeClosesIt() {
        String id = FxToolkit.call(() -> view.model().entries().get(3).id());
        FxToolkit.run(() -> view.select(id));
        assertEquals(id, FxToolkit.call(view::selectedId));
        assertTrue(FxToolkit.call(view::drawerOpen));
        assertEquals(id, FxToolkit.call(() -> view.scene().selectedId()), "map and table select together");
        assertEquals(id, FxToolkit.call(() -> view.table().getSelectionModel().getSelectedItem().entry().id()));
        assertTrue(FxToolkit.call(() -> view.handle(Command.CLOSE)));
        assertNull(FxToolkit.call(view::selectedId));
        assertFalse(FxToolkit.call(() -> view.handle(Command.CLOSE)));
    }

    @Test
    void radiosUnfoldUnderTheirNetwork() {
        String home = FxToolkit.call(() -> view.model().entries().stream().filter(e -> e.network().connected())
                .findFirst().orElseThrow().id());
        int before = FxToolkit.call(() -> view.table().getItems().size());
        FxToolkit.run(() -> view.toggleExpanded(home));
        assertEquals(before + 2, (int) FxToolkit.call(() -> view.table().getItems().size()));
        FxToolkit.run(() -> view.toggleExpanded(home));
        assertEquals(before, (int) FxToolkit.call(() -> view.table().getItems().size()));
    }

    @Test
    void columnsSortBothWays() {
        FxToolkit.run(() -> view.sortBy(NearbyModel.SortKey.SIGNAL, true));
        int weakest = FxToolkit.call(() -> view.table().getItems().getFirst().entry().network().strongest().signalDbm());
        FxToolkit.run(() -> view.sortBy(NearbyModel.SortKey.SIGNAL, false));
        int strongest = FxToolkit.call(() -> view.table().getItems().getFirst().entry().network().strongest()
                .signalDbm());
        assertTrue(weakest < strongest);
        FxToolkit.run(() -> view.sortBy(NearbyModel.SortKey.NETWORK, true));
        assertEquals("Atelier-Corp", FxToolkit.call(() -> view.table().getItems().getFirst().entry().network().ssid()));
    }

    @Test
    void autoRefreshRunsOnlyWhileSwitchedOnAndShown() {
        assertFalse(FxToolkit.call(() -> view.autoRefreshSwitch().isSelected()), "off by default");
        assertFalse(FxToolkit.call(view::autoRefreshRunning));
        FxToolkit.run(() -> view.autoRefreshSwitch().setSelected(true));
        assertTrue(FxToolkit.call(view::autoRefreshRunning));
        FxToolkit.run(view::onHidden);
        assertFalse(FxToolkit.call(view::autoRefreshRunning));
        FxToolkit.run(view::onShown);
        assertTrue(FxToolkit.call(view::autoRefreshRunning));
        FxToolkit.run(() -> view.autoRefreshSwitch().setSelected(false));
        assertFalse(FxToolkit.call(view::autoRefreshRunning));
    }

    @Test
    void aSwitchedOffRadioShowsWhatToDo() {
        NearbyView off = show(with(ScreenShots.radioOff()));
        try {
            assertEquals(StatePane.State.EMPTY, FxToolkit.call(() -> off.body().getState()));
            assertFalse(FxToolkit.call(() -> off.availability().available()));
            assertTrue(FxToolkit.call(() -> off.model().isEmpty()));
        } finally {
            FxToolkit.run(off::dispose);
        }
    }

    @Test
    void blockedResultsExplainLocationAccess() {
        NearbyView blocked = show(with(ScreenShots.locationBlocked()));
        try {
            assertEquals(StatePane.State.EMPTY, FxToolkit.call(() -> blocked.body().getState()));
        } finally {
            FxToolkit.run(blocked::dispose);
        }
    }

    @Test
    void theScreenIsInTheNavigationAfterTopology() {
        List<String> ids = Screen.ALL.stream().map(Screen::id).toList();
        assertEquals(ids.indexOf(ViewIds.TOPOLOGY) + 1, ids.indexOf(ViewIds.NEARBY));
        assertEquals(10, ids.size());
    }

    private AppContext with(WirelessService wireless) {
        AppContext app = f.app;
        return AppContext.builder(app.paths(), app.events()).demo(true).accounts(app.accounts())
                .settings(app.settings()).scans(app.scans()).network(app.network()).captures(app.captures())
                .history(app.history()).inventory(app.inventory()).insights(app.insights())
                .terminals(app.terminals()).wireless(wireless).build();
    }
}
