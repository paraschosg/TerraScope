package com.terrascope.ui.history;

import com.terrascope.core.AppContext;
import com.terrascope.core.AppPaths;
import com.terrascope.core.EventBus;
import com.terrascope.core.Events.AppEvent;
import com.terrascope.demo.SampleServices;
import com.terrascope.demo.SampleTime;
import com.terrascope.dev.FxToolkit;
import com.terrascope.ui.kit.Motion;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.UiContext;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.fail;

/** Sample services signed in, a shell for toasts and dialogs, and ways to wait. For screen tests. */
public final class ScreenFixture implements AutoCloseable {

    public final List<AppEvent> events = Collections.synchronizedList(new ArrayList<>());
    public final AppContext app;
    /** The manual sample time: nothing moves until a test advances it. */
    public final SampleTime time;
    public final UiContext ui;
    private final MainShell shell;

    public ScreenFixture(Path home) {
        FxToolkit.start();
        Motion.setAnimationsEnabled(false);
        time = SampleTime.manual(SampleTime.REFERENCE);
        SampleServices services = SampleServices.create(time, new EventBus());
        services.signInSampleUser();
        app = services.context(new AppPaths(home));
        app.events().subscribe(AppEvent.class, events::add);
        Clock clock = Clock.fixed(SampleTime.REFERENCE, ZoneOffset.UTC);
        shell = FxToolkit.call(() -> new MainShell(app, clock, List.of()));
        ui = shell.ui();
    }

    public void await(BooleanSupplier condition) {
        long end = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!FxToolkit.call(condition::getAsBoolean)) {
            if (System.nanoTime() > end) {
                fail("condition not reached");
            }
            app.events().drain(Duration.ofSeconds(1));
            FxToolkit.flush();
        }
    }

    public void settle() {
        for (int i = 0; i < 2; i++) {
            app.events().drain(Duration.ofSeconds(2));
            FxToolkit.flush();
        }
    }

    @Override
    public void close() {
        FxToolkit.run(shell::dispose);
        app.close();
    }
}
