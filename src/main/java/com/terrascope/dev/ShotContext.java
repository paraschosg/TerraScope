package com.terrascope.dev;

import com.terrascope.core.AppContext;
import com.terrascope.core.AppPaths;
import com.terrascope.core.EventBus;
import com.terrascope.demo.SampleServices;
import com.terrascope.demo.SampleTime;
import com.terrascope.model.capture.CaptureOptions;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.service.CaptureListener;
import com.terrascope.service.CaptureSession;
import com.terrascope.service.ScanJob;
import com.terrascope.service.ScanListener;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.Screen;
import com.terrascope.ui.shell.UiContext;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.BooleanSupplier;

/**
 * What a {@link Shot} can ask for: sample services on a manual clock that starts at
 * {@link SampleTime#REFERENCE} (so every picture is reproducible), an {@link AppContext} over them,
 * a {@link MainShell} around a screen, and ways to move time and wait. Everything it creates is
 * released when the shot is done.
 *
 * <p>Methods say on which thread they belong: {@code build} runs on the JavaFX thread, so
 * {@link #shell}, {@link #ui()} and {@link #app()} may be called there (the sample user signs in
 * without blocking the toolkit for long); {@link #advance}, {@link #settle} and {@link #waitUntil}
 * belong in {@code prepare}, off the JavaFX thread.
 */
public final class ShotContext implements AutoCloseable {

    private final double scale;
    private final List<MainShell> shells = new ArrayList<>();
    private final List<Runnable> cleanups = new ArrayList<>();
    private SampleServices samples;
    private AppContext app;
    private Path home;

    public ShotContext(double scale) {
        this.scale = scale;
    }

    /** The snapshot scale (1 or 2 usually). */
    public double scale() {
        return scale;
    }

    /** Sample services with "alex" signed in, created on first use. */
    public synchronized SampleServices samples() {
        return samples(true);
    }

    /**
     * Sample services; the first call decides whether the sample user is signed in.
     * {@code signedIn == false} serves the sign-in screen.
     */
    public synchronized SampleServices samples(boolean signedIn) {
        if (samples == null) {
            samples = SampleServices.create(SampleTime.manual(SampleTime.REFERENCE), new EventBus());
            if (signedIn) {
                samples.signInSampleUser();
            }
            app = samples.context(new AppPaths(home()));
        }
        return samples;
    }

    /** The context over {@link #samples()}: signed in unless {@code samples(false)} came first. */
    public synchronized AppContext app() {
        samples();
        return app;
    }

    /** A clock that reads sample time, in the system zone; hand it to anything showing times. */
    public Clock clock() {
        SampleServices services = samples();
        return new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneId.systemDefault();
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return Clock.fixed(instant(), zone);
            }

            @Override
            public Instant instant() {
                return services.time().now();
            }
        };
    }

    /** JavaFX thread: the shell over {@link #app()}, showing {@code viewId}. Disposed after the shot. */
    public MainShell shell(String viewId) {
        return shell(viewId, Screen.ALL);
    }

    /** JavaFX thread: a shell with other screens (e.g. one that fails on purpose). */
    public MainShell shell(String viewId, List<Screen> screens) {
        MainShell shell = new MainShell(app(), clock(), screens);
        shells.add(shell);
        shell.start(viewId);
        return shell;
    }

    /**
     * JavaFX thread: a {@link UiContext} for rendering one screen without the shell. Toasts and
     * dialogs work but are not in the picture.
     */
    public UiContext ui() {
        MainShell shell = new MainShell(app(), clock(), List.of());
        shells.add(shell);
        return shell.ui();
    }

    /** Off the JavaFX thread: moves sample time on in 50 ms steps, then {@link #settle()}s. */
    public void advance(Duration amount) {
        SampleTime time = samples().time();
        Duration step = Duration.ofMillis(50);
        if (amount.isZero()) {
            time.advance(Duration.ZERO);
        }
        for (Duration done = Duration.ZERO; done.compareTo(amount) < 0; done = done.plus(step)) {
            time.advance(step);
        }
        settle();
    }

    /**
     * Off the JavaFX thread: lets the event bus deliver what is queued and the JavaFX thread run
     * what the handlers posted.
     */
    public void settle() {
        for (int i = 0; i < 3; i++) {
            app().events().drain(Duration.ofSeconds(5));
            FxToolkit.flush();
        }
    }

    /**
     * Off the JavaFX thread: waits until {@code condition} (checked on the JavaFX thread) holds,
     * e.g. a background load filled a table.
     *
     * @throws IllegalStateException on timeout, so that the shot fails instead of showing a half state
     */
    public void waitUntil(BooleanSupplier condition, Duration timeout) {
        long end = System.nanoTime() + timeout.toNanos();
        while (!FxToolkit.call(condition::getAsBoolean)) {
            if (System.nanoTime() > end) {
                throw new IllegalStateException("Waited " + timeout.toMillis() + " ms in vain");
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        settle();
    }

    /**
     * Off the JavaFX thread: waits wall-clock time, for UI that refreshes on its own timer (the
     * status bar updates once per second).
     */
    public void pause(Duration wall) {
        try {
            Thread.sleep(wall.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        settle();
    }

    /** Runs on the JavaFX thread and returns the result. */
    public <T> T fx(Callable<T> work) {
        return FxToolkit.call(work);
    }

    /** Starts a sample scan with the "standard" profile (or the first one) on {@code targets}. */
    public ScanJob startSampleScan(String targets) throws Exception {
        AppContext context = app();
        List<ScanProfile> profiles = context.scans().profiles();
        ScanProfile profile = profiles.stream().filter(p -> p.id().equals("standard")).findFirst()
                .orElse(profiles.getFirst());
        ScanRequest request = ScanRequest.of(profile, targets,
                com.terrascope.model.scan.ScanEngineKind.BUILT_IN, context.settings().current().defaultTiming());
        return context.scans().start(request, new ScanListener() { });
    }

    /** Starts a sample live capture on the first adapter. */
    public CaptureSession startSampleCapture() throws Exception {
        AppContext context = app();
        String adapter = context.captures().interfaces().getFirst().id();
        return context.captures().start(CaptureOptions.defaults(adapter, 1_000_000), new CaptureListener() { });
    }

    /** Runs {@code cleanup} on the JavaFX thread when the shot is done (dispose a view, a scene). */
    public synchronized void onClose(Runnable cleanup) {
        cleanups.add(cleanup);
    }

    @Override
    public synchronized void close() {
        if (!cleanups.isEmpty()) {
            List<Runnable> toRun = List.copyOf(cleanups).reversed();
            cleanups.clear();
            FxToolkit.run(() -> toRun.forEach(Runnable::run));
        }
        if (!shells.isEmpty()) {
            List<MainShell> toDispose = List.copyOf(shells);
            shells.clear();
            FxToolkit.run(() -> toDispose.forEach(MainShell::dispose));
        }
        if (app != null) {
            app.close();
            app = null;
            samples = null;
        }
        if (home != null) {
            deleteQuietly(home);
            home = null;
        }
    }

    private Path home() {
        if (home == null) {
            try {
                home = Files.createTempDirectory("terrascope-shot-");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return home;
    }

    private static void deleteQuietly(Path root) {
        try (var paths = Files.walk(root)) {
            paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // a temp folder left behind is harmless
                }
            });
        } catch (IOException ignored) {
            // same
        }
    }
}
