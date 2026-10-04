package com.terrascope.ui.terminal;

import com.terrascope.core.AppContext;
import com.terrascope.core.AppPaths;
import com.terrascope.core.EventBus;
import com.terrascope.core.Events.AppEvent;
import com.terrascope.core.Events.Notified;
import com.terrascope.core.Events.SignedOut;
import com.terrascope.core.Events.TerminalClosed;
import com.terrascope.core.Events.TerminalCommand;
import com.terrascope.demo.SampleServices;
import com.terrascope.demo.SampleTime;
import com.terrascope.dev.FxToolkit;
import com.terrascope.model.Availability;
import com.terrascope.service.TerminalService;
import com.terrascope.ui.kit.Motion;
import com.terrascope.ui.shell.Command;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.NavRequest;
import com.terrascope.ui.shell.UiContext;
import javafx.scene.control.TextArea;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class TerminalViewTest {

    @TempDir
    Path home;

    private final List<AppEvent> events = Collections.synchronizedList(new ArrayList<>());
    private AppContext app;
    private MainShell shell;
    private TerminalView view;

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
        FxToolkit.run(() -> {
            if (view != null) {
                view.dispose();
            }
            if (shell != null) {
                shell.dispose();
            }
        });
        app.close();
    }

    private TerminalView show(AppContext context) {
        view = FxToolkit.call(() -> {
            shell = new MainShell(context, Clock.fixed(SampleTime.REFERENCE, ZoneOffset.UTC), List.of());
            UiContext ui = shell.ui();
            TerminalView created = new TerminalView(ui);
            created.onShown();
            return created;
        });
        await(() -> view.ready());
        return view;
    }

    private void await(BooleanSupplier condition) {
        long end = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!FxToolkit.call(condition::getAsBoolean)) {
            if (System.nanoTime() > end) {
                fail("condition not reached");
            }
            app.events().drain(Duration.ofSeconds(1));
            FxToolkit.flush();
        }
    }

    private void settle() {
        app.events().drain(Duration.ofSeconds(2));
        FxToolkit.flush();
        app.events().drain(Duration.ofSeconds(2));
        FxToolkit.flush();
    }

    private String transcript() {
        return FxToolkit.call(() -> ((TextArea) view.active().session.node()).getText());
    }

    private List<String> commands() {
        return events.stream().filter(TerminalCommand.class::isInstance)
                .map(e -> ((TerminalCommand) e).commandLine()).toList();
    }

    @Test
    void opensOneTerminalWhenShownAndSaysCommandsAreNotRecorded() {
        show(app);
        assertEquals(1, FxToolkit.call(() -> view.tabs().size()));
        assertEquals("PowerShell 1", FxToolkit.call(() -> view.active().title));
        assertEquals(TerminalView.NOT_RECORDED, FxToolkit.call(view::recordingText));
        assertTrue(FxToolkit.call(view::panelOpen));
    }

    @Test
    void terminalForDeviceOpensATitledTabAndLeavesTheCommandOnThePrompt() {
        show(app);
        FxToolkit.run(() -> view.accept(new NavRequest.TerminalForDevice("192.168.1.10", "Test-NetConnection 192.168.1.10")));
        settle();
        assertEquals(2, FxToolkit.call(() -> view.tabs().size()));
        assertEquals("192.168.1.10", FxToolkit.call(() -> view.active().title));
        assertTrue(FxToolkit.call(() -> view.active().host.getChildren().getFirst()
                .getAccessibleText().contains("Opened from 192.168.1.10.")));
        assertTrue(transcript().endsWith("Test-NetConnection 192.168.1.10"));
        assertTrue(commands().isEmpty(), "nothing was submitted");
    }

    @Test
    void runInTerminalSubmitsOnlyWhenAsked() {
        show(app);
        FxToolkit.run(() -> view.accept(new NavRequest.RunInTerminal("Get-NetRoute", false)));
        settle();
        assertTrue(commands().isEmpty());
        FxToolkit.run(() -> view.accept(new NavRequest.RunInTerminal("", true)));
        settle();
        assertEquals(List.of("Get-NetRoute"), commands());
    }

    @Test
    void quickCommandsInsertButNeverRun() {
        show(app);
        FxToolkit.run(() -> view.insertFirst(1, 0));
        settle();
        assertTrue(transcript().endsWith("Test-Connection 192.168.1.1 -Count 4"), transcript());
        assertTrue(commands().isEmpty());
        for (QuickCommands.Group group : QuickCommands.GROUPS) {
            for (QuickCommands.Entry entry : group.entries()) {
                String line = entry.line("10.0.0.1");
                assertFalse(line.contains("\r") || line.contains("\n"), line);
                assertFalse(line.contains(QuickCommands.PLACEHOLDER), line);
            }
        }
        assertEquals("Ping " + QuickCommands.FALLBACK_ADDRESS,
                new QuickCommands.Entry("x", "Ping {address}").line(null));
    }

    @Test
    void closingATabDisposesItsTerminal() {
        show(app);
        FxToolkit.run(view::closeActive);
        settle();
        assertTrue(FxToolkit.call(() -> view.tabs().isEmpty()));
        assertEquals(1, events.stream().filter(TerminalClosed.class::isInstance).count());
        assertTrue(events.stream().noneMatch(Notified.class::isInstance), "closing by hand says nothing");
    }

    @Test
    void aTabWhoseShellEndsClosesItselfWithTheExitCode() {
        show(app);
        FxToolkit.run(() -> view.accept(new NavRequest.RunInTerminal("exit", true)));
        await(() -> view.tabs().isEmpty());
        settle();
        assertTrue(events.stream().anyMatch(e -> e instanceof Notified n
                && n.message().equals(TerminalView.exitMessage("PowerShell 1", 0))));
    }

    @Test
    void signingOutClosesEveryTerminal() {
        show(app);
        FxToolkit.run(() -> view.accept(new NavRequest.TerminalForDevice("192.168.1.77", "")));
        settle();
        app.events().publish(new SignedOut(app.session().orElseThrow().user()));
        await(() -> view.tabs().isEmpty());
        assertEquals(2, events.stream().filter(TerminalClosed.class::isInstance).count());
    }

    @Test
    void theRecordingNoticeFollowsTheSetting() throws Exception {
        show(app);
        app.settings().update(app.settings().current().toBuilder().recordTerminalCommands(true).build());
        await(() -> view.recordingText().equals(TerminalView.RECORDED));
        assertEquals("Commands are recorded to your account", TerminalView.noticeText(true));
    }

    @Test
    void ctrlShiftPTogglesTheQuickCommands() {
        show(app);
        assertTrue(FxToolkit.call(() -> view.handle(Command.TOGGLE_PANEL)));
        assertFalse(FxToolkit.call(view::panelOpen));
        assertFalse(FxToolkit.call(() -> view.handle(Command.CLOSE)), "Esc belongs to the shell in the terminal");
    }

    @Test
    void withoutPowerShellTheScreenSaysSoAndOpensNothing() {
        TerminalService base = app.terminals();
        TerminalService missing = (TerminalService) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {TerminalService.class}, (proxy, method, args) -> method.getName().equals("availability")
                        ? Availability.missing("No shell", "powershell.exe was not found.", "Set the path.")
                        : method.invoke(base, args));
        AppContext context = AppContext.builder(app.paths(), app.events()).accounts(app.accounts())
                .settings(app.settings()).scans(app.scans()).network(app.network()).captures(app.captures())
                .history(app.history()).inventory(app.inventory()).insights(app.insights()).terminals(missing).build();
        show(context);
        assertTrue(FxToolkit.call(view::unavailable));
        assertTrue(FxToolkit.call(() -> view.tabs().isEmpty()));
        FxToolkit.run(() -> view.accept(new NavRequest.RunInTerminal("ipconfig", true)));
        assertTrue(FxToolkit.call(() -> view.tabs().isEmpty()));
    }

    @Test
    void disposeReleasesEveryTerminal() {
        show(app);
        FxToolkit.run(() -> view.accept(new NavRequest.TerminalForDevice("192.168.1.77", "")));
        FxToolkit.run(view::dispose);
        settle();
        assertEquals(2, events.stream().filter(TerminalClosed.class::isInstance).count());
    }
}
