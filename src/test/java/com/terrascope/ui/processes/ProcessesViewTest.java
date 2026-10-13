package com.terrascope.ui.processes;

import com.terrascope.core.AppContext;
import com.terrascope.demo.SampleTime;
import com.terrascope.dev.FxToolkit;
import com.terrascope.model.process.ProcessInfo;
import com.terrascope.service.ProcessService;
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
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProcessesViewTest {

    @TempDir
    Path home;

    private ScreenFixture f;
    private ProcessesView view;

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

    private ProcessesView show(AppContext app) {
        return FxToolkit.call(() -> {
            MainShell shell = new MainShell(app, Clock.fixed(SampleTime.REFERENCE, ZoneOffset.UTC), List.of());
            ProcessesView v = new ProcessesView(shell.ui());
            v.onShown();
            return v;
        });
    }

    private List<ProcessRows.Row> rows() {
        return FxToolkit.call(() -> List.copyOf(view.table().getItems()));
    }

    @Test
    void everyProcessIsListedBusiestFirstWithTheAnalysis() {
        int processes = FxToolkit.call(() -> view.snapshot().processes().size());
        assertTrue(processes > 60, "the sample computer runs " + processes);
        List<ProcessRows.Row> rows = rows();
        assertEquals(processes, rows.size());
        for (int i = 1; i < rows.size(); i++) {
            assertTrue(rows.get(i - 1).cpu() >= rows.get(i).cpu(), "sorted by CPU, busiest first");
        }
        assertEquals(StatePane.State.CONTENT, FxToolkit.call(() -> view.body().getState()));
        assertEquals(4, (int) FxToolkit.call(() -> view.snapshot().findings().size()));
        assertEquals(ProcessesView.COLLAPSED_FINDINGS, (int) FxToolkit.call(view::findingRowCount));
        FxToolkit.run(() -> view.showAll(true));
        assertEquals(4, (int) FxToolkit.call(view::findingRowCount));
        assertEquals(ViewIds.PROCESSES, view.id());
    }

    @Test
    void searchAndGrouping() {
        FxToolkit.run(() -> view.search("chrome"));
        List<ProcessRows.Row> chrome = rows();
        assertEquals(18, chrome.size());
        assertTrue(chrome.stream().allMatch(r -> r.exe().equals("chrome.exe")));
        FxToolkit.run(() -> view.search("9120"));
        assertEquals(List.of("updater.exe"), rows().stream().map(ProcessRows.Row::name).toList(), "a PID finds its process");

        FxToolkit.run(() -> {
            view.search("");
            view.group(true);
        });
        ProcessRows.Row browser = rows().stream().filter(r -> r.exe().equals("chrome.exe")).findFirst().orElseThrow();
        assertEquals(18, browser.count());
        assertTrue(browser.group());
        ProcessRows.Row services = rows().stream().filter(r -> r.exe().equals("svchost.exe")).findFirst().orElseThrow();
        assertEquals(22, services.count());
        assertEquals("Several users", services.user());
    }

    @Test
    void selectingShowsTheFileAndTheConnections() {
        FxToolkit.run(() -> view.selectPid(7420));
        assertTrue(FxToolkit.call(view::drawerOpen));
        f.await(() -> view.detailTexts().contains("0.0.0.0:3000"));
        List<String> texts = FxToolkit.call(view::detailTexts);
        assertTrue(texts.contains("Node.js"), texts.toString());
        assertTrue(texts.contains("TCP · Listening · every network"), texts.toString());
        assertTrue(texts.contains("Visual Studio Code (7300)"), "the parent by name");
        assertTrue(texts.stream().anyMatch(t -> t.contains("accepts connections from other computers")),
                "its finding is shown with it");
        assertTrue(FxToolkit.call(() -> view.handle(Command.CLOSE)));
        assertNull(FxToolkit.call(view::selectedKey));
        assertFalse(FxToolkit.call(view::drawerOpen));
    }

    @Test
    void endingAProcessRemovesItButWindowsStays() {
        FxToolkit.run(() -> view.selectPid(9120));
        FxToolkit.run(view::endSelectedConfirmed);
        f.settle();
        f.await(() -> view.selectedKey() == null);
        f.app.events().drain(java.time.Duration.ofSeconds(1));
        SampleTime time = sampleTime();
        time.advance(java.time.Duration.ofSeconds(1));
        f.await(() -> view.snapshot().process(9120).isEmpty());

        FxToolkit.run(() -> view.selectPid(800));
        FxToolkit.run(view::endSelectedConfirmed);
        f.settle();
        time.advance(java.time.Duration.ofSeconds(1));
        f.settle();
        assertTrue(FxToolkit.call(() -> view.snapshot().process(800).isPresent()), "lsass.exe is never ended");
    }

    @Test
    void performanceChartsStartFull() {
        PerformancePane pane = FxToolkit.call(view::performance);
        FxToolkit.run(() -> view.tab(ProcessesView.Tab.PERFORMANCE));
        assertTrue(FxToolkit.call(() -> pane.samples(PerformancePane.Resource.CPU)) >= 59);
        assertEquals(8, (int) FxToolkit.call(pane::coreCount));
        FxToolkit.run(() -> pane.select(PerformancePane.Resource.MEMORY));
        assertTrue(FxToolkit.call(pane::figureTexts).stream().anyMatch(t -> t.startsWith("Committed: ")));
        assertTrue(FxToolkit.call(() -> pane.valueText(PerformancePane.Resource.DISK)).startsWith("Read "));
    }

    @Test
    void pauseHoldsTheNumbers() {
        java.time.Instant before = FxToolkit.call(() -> view.snapshot().at());
        FxToolkit.run(view::pauseOrResume);
        assertTrue(FxToolkit.call(view::paused));
        f.settle();
        sampleTime().advance(java.time.Duration.ofSeconds(3));
        f.settle();
        assertEquals(before, FxToolkit.call(() -> view.snapshot().at()));
    }

    @Test
    void withoutProcessMonitoringTheScreenSaysSo() {
        AppContext app = f.app;
        AppContext without = AppContext.builder(app.paths(), app.events()).demo(true)
                .accounts(app.accounts()).settings(app.settings()).scans(app.scans()).network(app.network())
                .captures(app.captures()).history(app.history()).inventory(app.inventory())
                .insights(app.insights()).terminals(app.terminals())
                .processes(ProcessService.absent()).build();
        ProcessesView absent = show(without);
        try {
            f.await(() -> absent.body().getState() == StatePane.State.EMPTY);
        } finally {
            FxToolkit.run(absent::dispose);
        }
    }

    @Test
    void theScreenIsInTheSidebarAfterSystem() {
        List<String> ids = Screen.ALL.stream().map(Screen::id).toList();
        assertEquals(ids.indexOf(ViewIds.SYSTEM) + 1, ids.indexOf(ViewIds.PROCESSES));
    }

    @Test
    void rowsAndCharts() {
        ProcessInfo a = new ProcessInfo(1, 0, "a.exe", "App", "C:\\a.exe", java.time.Instant.EPOCH, 0.1,
                java.time.Duration.ZERO, 10, 10, 10, 1, 1, 0.2, 2, 3, 1, "PC\\sam", 1, 0, false);
        ProcessInfo b = new ProcessInfo(2, 0, "a.exe", "App", "C:\\a.exe", java.time.Instant.EPOCH, 0.2,
                java.time.Duration.ZERO, 20, 20, 20, 2, 2, 0.5, 2, 3, 1, "PC\\kim", 0, 2, false);
        List<ProcessRows.Row> grouped = ProcessRows.rows(List.of(a, b), true, "");
        assertEquals(1, grouped.size());
        assertEquals(0.3, grouped.getFirst().cpu(), 1e-9);
        assertEquals(30, grouped.getFirst().memory());
        assertEquals(0.5, grouped.getFirst().gpu(), 1e-9, "the busiest member");
        assertEquals("Several users", grouped.getFirst().user());
        assertEquals(2, ProcessRows.rows(List.of(a, b), false, "app").size());
        assertEquals(1, ProcessRows.rows(List.of(a, b), false, "kim").size());
        assertEquals("12 %", ProcessWords.cpu(0.124));
        assertEquals("9.4 %", ProcessWords.cpu(0.094));
        assertEquals("0.3 %", ProcessWords.cpu(0.003));
        assertEquals("0 %", ProcessWords.cpu(0.0001));
        assertEquals("sam", ProcessWords.user("PC\\sam"));
        assertEquals("1 · 2 open", ProcessWords.network(1, 2));
        assertEquals(1024, TimeChart.niceMaximum(10));
        assertEquals(2048, TimeChart.niceMaximum(1500));
        assertEquals(5L * 1024 * 1024, TimeChart.niceMaximum(3.1 * 1024 * 1024));
    }

    private SampleTime sampleTime() {
        return f.time;
    }
}
