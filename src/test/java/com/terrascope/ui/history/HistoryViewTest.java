package com.terrascope.ui.history;

import com.terrascope.core.Events.Notified;
import com.terrascope.dev.FxToolkit;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.ui.shell.Command;
import com.terrascope.ui.shell.NavRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HistoryViewTest {

    @TempDir
    Path home;

    private ScreenFixture f;
    private HistoryView view;

    @BeforeEach
    void setUp() {
        f = new ScreenFixture(home);
        view = FxToolkit.call(() -> {
            HistoryView created = new HistoryView(f.ui);
            created.onShown();
            return created;
        });
        f.await(() -> view.loaded());
    }

    @AfterEach
    void tearDown() {
        FxToolkit.run(view::dispose);
        f.close();
    }

    @Test
    void devicesFirstWithTheSummaryLine() {
        List<Device> all = f.app.inventory().devices("");
        assertEquals(HistoryView.Kind.DEVICES, FxToolkit.call(view::kind));
        assertEquals(all.size(), FxToolkit.call(view::rows));
        assertEquals(DeviceStatus.summary(all), FxToolkit.call(view::summaryText));
        assertTrue(FxToolkit.call(view::summaryText).matches("\\d+ devices, \\d+ new, \\d+ offline"));
    }

    @Test
    void searchNarrowsTheList() {
        FxToolkit.run(() -> view.search("nas"));
        f.await(() -> view.loaded() && view.rows() == f.app.inventory().devices("nas").size());
        assertTrue(FxToolkit.call(view::rows) < f.app.inventory().devices("").size());
    }

    @Test
    void showScanSwitchesToScansAndOpensIt() {
        ScanRecord newest = f.app.history().scans("", 1, 0).getFirst();
        FxToolkit.run(() -> view.accept(new NavRequest.ShowScan(newest.id())));
        f.await(() -> view.kind() == HistoryView.Kind.SCANS && view.loaded() && view.detailOpen());
        assertTrue(FxToolkit.call(() -> view.handle(Command.CLOSE)));
        assertFalse(FxToolkit.call(view::detailOpen));
        assertFalse(FxToolkit.call(() -> view.handle(Command.CLOSE)), "nothing left to close");
    }

    @Test
    void showDeviceClearsTheSearchAndSelectsIt() {
        FxToolkit.run(() -> view.search("printer"));
        f.await(() -> view.loaded());
        FxToolkit.run(() -> view.accept(new NavRequest.ShowDevice("192.168.1.10")));
        f.await(() -> view.loaded() && view.detailOpen());
        assertEquals(f.app.inventory().devices("").size(), FxToolkit.call(view::rows));
    }

    @Test
    void anUnknownDeviceIsSaidSo() {
        FxToolkit.run(() -> view.accept(new NavRequest.ShowDevice("10.9.9.9")));
        f.settle();
        f.await(() -> f.events.stream().anyMatch(e -> e instanceof Notified n && n.message().contains("10.9.9.9")));
        assertFalse(FxToolkit.call(view::detailOpen));
    }

    @Test
    void reloadsWhenTheInventoryChanges() {
        int before = FxToolkit.call(view::rows);
        Device some = f.app.inventory().devices("").getLast();
        f.app.inventory().forget(some.id());
        f.await(() -> view.loaded() && view.rows() == before - 1);
    }

    @Test
    void capturesAndScansHaveTheirOwnSummaries() {
        FxToolkit.run(() -> view.showKind(HistoryView.Kind.CAPTURES));
        f.await(() -> view.loaded() && view.kind() == HistoryView.Kind.CAPTURES);
        assertTrue(FxToolkit.call(view::summaryText).startsWith(f.app.history().captures(500, 0).size() + " capture"));
        FxToolkit.run(() -> view.showKind(HistoryView.Kind.SCANS));
        f.await(() -> view.loaded() && view.kind() == HistoryView.Kind.SCANS);
        assertEquals(HistoryText.scanSummary(f.app.history().scans("", 500, 0)), FxToolkit.call(view::summaryText));
        assertTrue(HistoryView.csv(HistoryView.Kind.SCANS, f.app.history().scans("", 500, 0)).startsWith("id,started"));
    }
}
