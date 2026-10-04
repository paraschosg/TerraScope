package com.terrascope.ui.topology;

import com.terrascope.dev.FxToolkit;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.topology.NodeRole;
import com.terrascope.model.topology.NodeStatus;
import com.terrascope.ui.history.ScreenFixture;
import com.terrascope.ui.shell.Command;
import com.terrascope.ui.shell.NavRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TopologyViewTest {

    @TempDir
    Path home;

    private ScreenFixture f;
    private TopologyView view;

    @BeforeEach
    void setUp() {
        f = new ScreenFixture(home);
        view = FxToolkit.call(() -> {
            TopologyView created = new TopologyView(f.ui);
            created.onShown();
            return created;
        });
        f.await(() -> view.loaded());
    }

    @AfterEach
    void tearDown() {
        FxToolkit.run(() -> {
            view.onHidden();
            view.dispose();
        });
        f.close();
    }

    @Test
    void theMapHoldsEveryDeviceAroundTheGateway() {
        MapModel model = FxToolkit.call(view::model);
        assertEquals(f.app.inventory().devices("").size(), model.devices().size());
        assertEquals(1, model.graph().nodes().stream().filter(n -> n.role() == NodeRole.GATEWAY).count());
        assertEquals(1, model.graph().nodes().stream().filter(n -> n.role() == NodeRole.THIS_COMPUTER).count());
    }

    @Test
    void showDeviceSelectsItOnTheMapAndInTheList() {
        FxToolkit.run(() -> view.accept(new NavRequest.ShowDevice("192.168.1.10")));
        Device nas = f.app.inventory().deviceByAddress("192.168.1.10").orElseThrow();
        assertEquals("device:" + nas.id(), FxToolkit.call(view::selectedId));
        assertTrue(FxToolkit.call(view::detailOpen));
        assertTrue(FxToolkit.call(() -> view.handle(Command.CLOSE)));
        assertNull(FxToolkit.call(view::selectedId));
        assertFalse(FxToolkit.call(view::detailOpen));
    }

    @Test
    void aGroupOpensASummaryNotADevice() {
        FxToolkit.run(() -> view.selectNode("aggregate:192.168.1.0/24"));
        assertTrue(FxToolkit.call(view::detailOpen));
        assertTrue(FxToolkit.call(() -> view.model().device("aggregate:192.168.1.0/24").isEmpty()));
    }

    @Test
    void theDeviceListTogglesWithCtrlShiftP() {
        assertTrue(FxToolkit.call(view::listOpen));
        assertTrue(FxToolkit.call(() -> view.handle(Command.TOGGLE_PANEL)));
        assertFalse(FxToolkit.call(view::listOpen));
    }

    @Test
    void theMapIsRebuiltWhenTheInventoryChanges() {
        Device fresh = f.app.inventory().devices("").stream().filter(Device::recent).findFirst().orElseThrow();
        String id = "device:" + fresh.id();
        assertEquals(NodeStatus.NEW, statusOf(id));
        f.app.inventory().markKnown(fresh.id());
        f.await(() -> view.loaded() && statusOf(id) != NodeStatus.NEW);
    }

    private NodeStatus statusOf(String id) {
        return FxToolkit.call(() -> view.model().graph().nodes().stream().filter(n -> n.id().equals(id))
                .findFirst().orElseThrow().status());
    }
}
