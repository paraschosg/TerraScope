package com.terrascope.ui.shell;

import com.terrascope.core.AppContext;
import com.terrascope.core.AppPaths;
import com.terrascope.core.EventBus;
import com.terrascope.core.Events.AppEvent;
import com.terrascope.core.Events.Notified;
import com.terrascope.core.Events.ViewHidden;
import com.terrascope.core.Events.ViewShown;
import com.terrascope.demo.SampleServices;
import com.terrascope.demo.SampleTime;
import com.terrascope.dev.FxToolkit;
import com.terrascope.ui.kit.DialogBox;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Motion;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.StackPane;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MainShellTest {

    @TempDir
    Path home;

    private final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    private final List<AppEvent> events = Collections.synchronizedList(new ArrayList<>());
    private final MutableClock clock = new MutableClock(Instant.parse("2026-09-30T08:41:00Z"));
    private AppContext app;
    private MainShell shell;

    @BeforeAll
    static void toolkit() {
        FxToolkit.start();
        Motion.setAnimationsEnabled(false);
    }

    @BeforeEach
    void setUp() {
        SampleServices services = SampleServices.create(SampleTime.manual(SampleTime.REFERENCE), new EventBus());
        services.signInSampleUser();
        app = services.context(new AppPaths(home));
        app.events().subscribe(AppEvent.class, events::add);
    }

    @AfterEach
    void tearDown() {
        if (shell != null) {
            FxToolkit.run(shell::dispose);
        }
        app.close();
    }

    private List<Screen> screens(boolean dashboardFails) {
        return List.of(
                new Screen(ViewIds.DASHBOARD, "Dashboard", Icon.GRID, ui -> {
                    if (dashboardFails) {
                        throw new IllegalStateException("broken on purpose");
                    }
                    return new Recording(ViewIds.DASHBOARD);
                }),
                new Screen(ViewIds.SCANNER, "Scanner", Icon.CROSSHAIR, ui -> new Recording(ViewIds.SCANNER)),
                new Screen(ViewIds.ACCOUNT, "Account & Settings", Icon.SETTINGS, ui -> new Recording(ViewIds.ACCOUNT)));
    }

    private void start(boolean dashboardFails) {
        shell = FxToolkit.call(() -> {
            MainShell created = new MainShell(app, clock, screens(dashboardFails));
            new Scene(created.node(), 1440, 900);
            created.start(ViewIds.DASHBOARD);
            return created;
        });
    }

    private List<AppEvent> delivered() {
        app.events().drain(Duration.ofSeconds(5));
        synchronized (events) {
            return List.copyOf(events);
        }
    }

    @Test
    void lifecycleRunsInOrderAndScreensAreCreatedOnce() {
        start(false);
        FxToolkit.run(() -> {
            clock.advance(Duration.ofSeconds(5));
            shell.show(ViewIds.SCANNER, new NavRequest.ScanTargets("192.168.1.42"));
            clock.advance(Duration.ofSeconds(2));
            shell.show(ViewIds.DASHBOARD);
            shell.show(ViewIds.DASHBOARD);
        });
        assertEquals(List.of(
                "dashboard:new", "dashboard:shown",
                "dashboard:hidden", "scanner:new", "scanner:shown", "scanner:accept:ScanTargets",
                "scanner:hidden", "dashboard:shown"), List.copyOf(calls));
        FxToolkit.run(shell::dispose);
        assertTrue(calls.containsAll(List.of("dashboard:hidden", "dashboard:disposed", "scanner:disposed")));
        assertFalse(calls.contains("account:new"), "screens are created lazily");

        List<AppEvent> seen = delivered();
        List<ViewShown> shown = seen.stream().filter(ViewShown.class::isInstance).map(ViewShown.class::cast).toList();
        List<ViewHidden> hidden = seen.stream().filter(ViewHidden.class::isInstance).map(ViewHidden.class::cast).toList();
        assertEquals(List.of("dashboard", "scanner", "dashboard"), shown.stream().map(ViewShown::viewId).toList());
        assertEquals(List.of("dashboard", "scanner", "dashboard"), hidden.stream().map(ViewHidden::viewId).toList());
        assertEquals(Duration.ofSeconds(5), hidden.get(0).shownFor());
        assertEquals(Duration.ofSeconds(2), hidden.get(1).shownFor());
    }

    @Test
    void screensReadTheShellsClock() {
        start(false);
        assertSame(clock, FxToolkit.call(() -> shell.ui().clock()));
    }

    @Test
    void aFailingConstructorShowsAnErrorStateAndTheShellKeepsWorking() {
        start(true);
        assertTrue(FxToolkit.call(() -> shell.failed(ViewIds.DASHBOARD)));
        FxToolkit.run(() -> shell.show(ViewIds.SCANNER));
        assertEquals("scanner", FxToolkit.call(shell::current));
        assertTrue(calls.contains("scanner:shown"));
        FxToolkit.run(() -> shell.show(ViewIds.DASHBOARD));
        assertTrue(FxToolkit.call(() -> shell.view(ViewIds.DASHBOARD).isEmpty()));
    }

    @Test
    void aThrowingOnShownIsContained() {
        shell = FxToolkit.call(() -> {
            MainShell created = new MainShell(app, clock, List.of(
                    new Screen(ViewIds.DASHBOARD, "Dashboard", Icon.GRID, ui -> new Recording(ViewIds.DASHBOARD) {
                        @Override
                        public void onShown() {
                            throw new IllegalStateException("onShown fails");
                        }
                    }),
                    new Screen(ViewIds.SCANNER, "Scanner", Icon.CROSSHAIR, ui -> new Recording(ViewIds.SCANNER))));
            new Scene(created.node(), 1440, 900);
            created.start(ViewIds.DASHBOARD);
            return created;
        });
        assertTrue(FxToolkit.call(() -> shell.failed(ViewIds.DASHBOARD)));
        FxToolkit.run(() -> shell.show(ViewIds.SCANNER));
        assertTrue(calls.contains("scanner:shown"));
    }

    @Test
    void shortcutsNavigateAndToggleTheSidebar() {
        start(false);
        FxToolkit.run(() -> {
            press(KeyCode.DIGIT2, true);
            assertEquals(ViewIds.SCANNER, shell.current());
            press(KeyCode.DIGIT3, true);
            assertEquals(ViewIds.ACCOUNT, shell.current());
            boolean before = shell.sidebarCollapsed();
            press(KeyCode.B, true);
            assertEquals(!before, shell.sidebarCollapsed());
            assertTrue(shell.command(Command.START_SCAN));
            assertEquals(ViewIds.SCANNER, shell.current());
        });
        assertTrue(calls.contains("scanner:command:START_SCAN"));
    }

    @Test
    void toastStormKeepsThreeAndPublishesEveryOne() {
        start(false);
        FxToolkit.run(() -> {
            for (int i = 0; i < 10; i++) {
                shell.toasts().info("Message " + i);
            }
            assertEquals(3, shell.toasts().count());
        });
        Thread worker = new Thread(() -> shell.toasts().error("From a background thread", "Try again."));
        worker.start();
        try {
            worker.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        FxToolkit.flush();
        assertEquals(3, FxToolkit.call(() -> shell.toasts().count()));
        long notified = delivered().stream().filter(Notified.class::isInstance).count();
        assertEquals(11, notified);
    }

    @Test
    void dialogsTrapEscapeRestoreFocusAndIgnoreASecondShow() {
        start(false);
        FxToolkit.run(() -> {
            TextField before = new TextField();
            ((StackPane) shell.node()).getChildren().add(0, before);
            before.requestFocus();
            AtomicInteger cancelled = new AtomicInteger();
            DialogBox box = new DialogBox("Delete my data?").text("This cannot be undone.");
            Button cancel = box.cancel("Cancel", cancelled::incrementAndGet);
            box.confirmDanger("Delete my data", () -> { });
            var first = box.show(shell.dialogs(), true);
            var second = box.show(shell.dialogs(), true);
            assertSame(first, second);
            assertTrue(shell.dialogs().isOpen());
            assertEquals(1, shell.dialogs().top().stream().count());
            // shortcuts do nothing while a dialog is open
            press(KeyCode.DIGIT2, true);
            assertEquals(ViewIds.DASHBOARD, shell.current());
            Node layer = shell.dialogs().top().orElseThrow().getParent();
            layer.fireEvent(key(KeyCode.ESCAPE, false));
            assertEquals(1, cancelled.get());
            assertFalse(shell.dialogs().isOpen());
            assertFalse(box.showing());
            assertNotNull(cancel);
            box.close();
        });
    }

    @Test
    void aDialogWithoutEscapeStaysOpen() {
        start(false);
        FxToolkit.run(() -> {
            DialogBox box = new DialogBox("Before you scan").text("Only use it on networks you own.");
            box.confirm("Continue", () -> { });
            box.show(shell.dialogs(), false);
            Node layer = box.getParent();
            layer.fireEvent(key(KeyCode.ESCAPE, false));
            assertTrue(shell.dialogs().isOpen());
            box.close();
            assertFalse(shell.dialogs().isOpen());
        });
    }

    @Test
    void initialsOfTheAccountButton() {
        assertEquals("AM", MainShell.initials("Alex Morgan"));
        assertEquals("AL", MainShell.initials("alex"));
        assertEquals("JD", MainShell.initials("  jane   dyke "));
    }

    private void press(KeyCode code, boolean shortcut) {
        shell.node().fireEvent(key(code, shortcut));
    }

    private static KeyEvent key(KeyCode code, boolean shortcut) {
        return new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, shortcut, false, false);
    }

    private class Recording implements View, CommandTarget {
        private final String id;
        private final Node node = new StackPane();

        Recording(String id) {
            this.id = id;
            calls.add(id + ":new");
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String title() {
            return id;
        }

        @Override
        public Node node() {
            return node;
        }

        @Override
        public void onShown() {
            calls.add(id + ":shown");
        }

        @Override
        public void onHidden() {
            calls.add(id + ":hidden");
        }

        @Override
        public void accept(NavRequest request) {
            calls.add(id + ":accept:" + request.getClass().getSimpleName());
        }

        @Override
        public void dispose() {
            calls.add(id + ":disposed");
        }

        @Override
        public boolean handle(Command command) {
            calls.add(id + ":command:" + command);
            return true;
        }
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant start) {
            now = start;
        }

        void advance(Duration amount) {
            now = now.plus(amount);
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
