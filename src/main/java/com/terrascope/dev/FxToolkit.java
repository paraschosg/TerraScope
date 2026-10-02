package com.terrascope.dev;

import javafx.application.Platform;

import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Starts the JavaFX toolkit from a plain {@code main} or a test, without an {@code Application}
 * and without ever showing a window, and runs code on the JavaFX thread and waits for it. Also
 * the hard watchdog that keeps automated runs from hanging. Thread-safe.
 */
public final class FxToolkit {

    private static final AtomicBoolean STARTED = new AtomicBoolean();

    private FxToolkit() {
    }

    /** Idempotent; blocks until the JavaFX thread runs. The toolkit does not exit when no window is open. */
    public static void start() {
        if (!STARTED.compareAndSet(false, true)) {
            return;
        }
        CountDownLatch latch = new CountDownLatch(1);
        try {
            Platform.startup(latch::countDown);
        } catch (IllegalStateException alreadyRunning) {
            latch.countDown();
        }
        Platform.setImplicitExit(false);
        try {
            if (!latch.await(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("The JavaFX toolkit did not start within 20 s");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /**
     * Halts the JVM with exit code 3 after {@code seconds}, without running shutdown hooks. A
     * daemon thread: a normal exit ends it.
     */
    public static void watchdog(int seconds) {
        Thread thread = new Thread(() -> {
            try {
                Thread.sleep(seconds * 1000L);
            } catch (InterruptedException e) {
                return;
            }
            System.err.println("WATCHDOG: " + seconds + " s exceeded, halting");
            Runtime.getRuntime().halt(3);
        }, "terrascope-watchdog");
        thread.setDaemon(true);
        thread.start();
    }

    /** Runs on the JavaFX thread (inline when already there) and returns the result; rethrows failures. */
    public static <T> T call(Callable<T> work) {
        try {
            if (Platform.isFxApplicationThread()) {
                return work.call();
            }
            FutureTask<T> task = new FutureTask<>(work);
            Platform.runLater(task);
            return task.get(120, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(cause);
        } catch (TimeoutException e) {
            throw new IllegalStateException("The JavaFX thread did not answer within 120 s", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static void run(Runnable work) {
        call(() -> {
            work.run();
            return null;
        });
    }

    /** Waits until everything queued on the JavaFX thread before this call has run. Not on the JavaFX thread. */
    public static void flush() {
        run(() -> { });
    }

    /** Stops the toolkit and the JVM. */
    public static void exit(int code) {
        try {
            Platform.exit();
        } finally {
            System.exit(code);
        }
    }
}
