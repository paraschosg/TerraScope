package com.terrascope.ui.capture;

import com.terrascope.core.AppContext;
import com.terrascope.core.AppPaths;
import com.terrascope.core.EventBus;
import com.terrascope.demo.SampleServices;
import com.terrascope.demo.SampleTime;
import com.terrascope.dev.FxToolkit;
import com.terrascope.model.capture.PacketSummary;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.ui.kit.Motion;
import com.terrascope.ui.shell.Command;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.NavRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The capture screen on the sample services, without a window. */
class CaptureViewTest {

    @TempDir
    Path home;

    private SampleServices services;
    private AppContext app;
    private MainShell shell;
    private CaptureView view;

    @BeforeAll
    static void toolkit() {
        FxToolkit.start();
        Motion.setAnimationsEnabled(false);
    }

    @BeforeEach
    void setUp() {
        services = SampleServices.create(SampleTime.manual(SampleTime.REFERENCE), new EventBus());
        services.signInSampleUser();
        app = services.context(new AppPaths(home));
        view = fx(() -> {
            shell = new MainShell(app, Clock.systemUTC(), List.of());
            CaptureView created = new CaptureView(shell.ui());
            created.onShown();
            return created;
        });
        waitFor(view::setupLoaded);
    }

    @AfterEach
    void tearDown() {
        FxToolkit.run(() -> {
            view.dispose();
            shell.dispose();
        });
        app.close();
    }

    private static <T> T fx(Callable<T> work) {
        return FxToolkit.call(work);
    }

    private static void waitFor(BooleanSupplier condition) {
        long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!FxToolkit.call(condition::getAsBoolean)) {
            if (System.nanoTime() > end) {
                throw new AssertionError("Condition not reached in time");
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }

    private void advance(Duration amount) {
        for (Duration done = Duration.ZERO; done.compareTo(amount) < 0; done = done.plusMillis(50)) {
            services.time().advance(Duration.ofMillis(50));
        }
        app.events().drain(Duration.ofSeconds(5));
        FxToolkit.flush();
    }

    private void startCapturing(int seconds) {
        FxToolkit.run(view::startNow);
        waitFor(view::capturing);
        advance(Duration.ofSeconds(seconds));
        waitFor(() -> view.rowCount() > 0);
    }

    @Test
    void startsOnTheConnectionCarryingTheDefaultRoute() {
        assertTrue(view.driverAvailable());
        assertEquals("Wi-Fi", fx(() -> view.startPage().list().getSelectionModel().getSelectedItem().name()));
        assertFalse(view.hasSession());
        assertEquals(view.startPage().node(), fx(() -> view.node() instanceof javafx.scene.layout.StackPane s
                ? s.getChildren().getFirst() : null));
    }

    @Test
    void capturedPacketsFillTheListAndCountAsUnsaved() {
        startCapturing(3);
        assertTrue(view.unsaved());
        assertEquals("Stop capture", fx(() -> view.startStopButton().getText()));
        FxToolkit.run(view::stopNow);
        waitFor(view::sessionStopped);
        assertEquals("Start capture", fx(() -> view.startStopButton().getText()));
        int rows = fx(view::rowCount);
        advance(Duration.ofSeconds(2));
        assertEquals(rows, fx(view::rowCount), "nothing arrives after stop");
    }

    @Test
    void selectingAPacketDecodesItAndTheFilterKeepsIt() {
        startCapturing(4);
        FxToolkit.run(() -> view.stopNow());
        waitFor(view::sessionStopped);
        assertTrue(fx(() -> view.selectFirst(s -> s.protocol() == ProtocolKind.DNS)));
        waitFor(view::detailShown);
        int selected = fx(view::selectedPacket);
        assertFalse(fx(() -> view.packetTable().followProperty().get()), "selecting switches Follow latest off");

        FxToolkit.run(() -> view.applyFilterText("dns"));
        waitFor(() -> "dns".equals(view.appliedFilter()) && view.selectedPacket() == selected);
        assertTrue(fx(() -> view.packetTable().rowCount() > 0));
        PacketSummary first = fx(() -> view.packetTable().summary(0));
        assertTrue(first.protocol() == ProtocolKind.DNS || first.protocol() == ProtocolKind.MDNS
                || first.protocol() == ProtocolKind.LLMNR, first.protocol().toString());

        FxToolkit.run(() -> view.applyFilterText("arp && dns"));
        waitFor(() -> "arp && dns".equals(view.appliedFilter()));
        waitFor(() -> view.selectedPacket() < 0 && !view.detailShown());
        assertEquals(0, fx(view::rowCount));
    }

    @Test
    void anInvalidDisplayFilterIsNotApplied() {
        startCapturing(2);
        FxToolkit.run(() -> view.typeDisplayFilter("tcp.port =="));
        assertFalse(fx(() -> view.filterBar().valid()));
        FxToolkit.run(() -> view.applyFilterText("tcp.port =="));
        assertEquals("", fx(view::appliedFilter));
    }

    @Test
    void replacingUnsavedPacketsAsksFirst() {
        startCapturing(2);
        boolean[] proceeded = {false};
        FxToolkit.run(() -> view.confirmReplace(() -> proceeded[0] = true));
        assertFalse(proceeded[0]);
        assertTrue(fx(() -> shell.dialogs().isOpen()));
        FxToolkit.run(() -> shell.dialogs().closeAll());
    }

    @Test
    void aDisconnectedConnectionAsksBeforeCapturing() {
        FxToolkit.run(() -> view.startPage().list().getItems().stream()
                .filter(i -> i.name().equals("Ethernet")).findFirst()
                .ifPresent(i -> view.startPage().list().getSelectionModel().select(i)));
        assertFalse(fx(() -> view.startPage().list().getSelectionModel().getSelectedItem().up()),
                "the sample Ethernet adapter is not connected");
        FxToolkit.run(() -> view.startStopButton().fire());
        assertTrue(fx(() -> shell.dialogs().isOpen()), "a disconnected adapter asks first");
        assertFalse(fx(view::hasSession), "nothing starts before the answer");
        FxToolkit.run(() -> shell.dialogs().closeAll());
    }

    @Test
    void shortcutsStartStopAndFocusTheFilter() {
        assertFalse(fx(() -> view.handle(Command.FOCUS_DISPLAY_FILTER)), "no filter before a capture");
        assertTrue(fx(() -> view.handle(Command.TOGGLE_CAPTURE)));
        waitFor(view::capturing);
        assertTrue(fx(() -> view.handle(Command.FOCUS_DISPLAY_FILTER)));
        assertTrue(fx(() -> view.handle(Command.TOGGLE_CAPTURE)));
        waitFor(view::sessionStopped);
        assertFalse(fx(() -> view.handle(Command.CLOSE)));
        FxToolkit.run(() -> view.openStatistics(StatisticsPanel.Tab.PROTOCOLS));
        waitFor(view::statisticsLoaded);
        assertTrue(fx(() -> view.handle(Command.CLOSE)));
    }

    @Test
    void aHostRequestBeforeACaptureWaitsForIt() {
        FxToolkit.run(() -> view.accept(new NavRequest.CaptureHost("192.168.1.10")));
        assertEquals("ip.addr == 192.168.1.10", fx(view::appliedFilter));
        FxToolkit.run(view::startNow);
        waitFor(view::capturing);
        advance(Duration.ofSeconds(12));
        waitFor(() -> "ip.addr == 192.168.1.10".equals(view.appliedFilter()) && view.rowCount() > 0);
        PacketSummary s = fx(() -> view.packetTable().summary(0));
        assertTrue(s.source().equals("192.168.1.10") || s.destination().equals("192.168.1.10"),
                s.source() + " > " + s.destination());
    }

    @Test
    void anOpenedFileIsReadToTheEndAndIsNotUnsaved() {
        FxToolkit.run(() -> view.accept(new NavRequest.OpenCaptureFile(home.resolve("missing.pcap"))));
        waitFor(view::hasSession);
        advance(Duration.ofMillis(200));
        waitFor(() -> view.sessionStopped() && view.rowCount() > 0);
        assertFalse(view.unsaved());
        assertNotEquals(0, fx(view::rowCount));
    }

    @Test
    void disposeStopsTheCapture() {
        startCapturing(1);
        FxToolkit.run(view::dispose);
        assertFalse(fx(view::hasSession));
    }
}
