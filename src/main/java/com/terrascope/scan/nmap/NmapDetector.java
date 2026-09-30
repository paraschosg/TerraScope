package com.terrascope.scan.nmap;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Keeps the latest {@link NmapSetup}. Thread-safe. Detection starts nmap once to read its
 * version, so it runs in the background whenever the configured path changes, and callers that
 * need the answer before it is there wait for it.
 */
public final class NmapDetector {

    private static final Logger LOG = System.getLogger(NmapDetector.class.getName());

    private final NmapLocator locator;
    private final Supplier<String> configuredPath;
    private final Executor background;
    private final Consumer<NmapSetup> onDetected;
    private CompletableFuture<NmapSetup> latest;
    private String latestPath;

    /**
     * @param configuredPath the nmap path of the current settings; never blocks
     * @param onDetected     receives the setup of the latest detection, on a background thread, while
     *                       no other detection can start
     */
    public NmapDetector(NmapLocator locator, Supplier<String> configuredPath, Executor background,
                        Consumer<NmapSetup> onDetected) {
        this.locator = locator;
        this.configuredPath = configuredPath;
        this.background = background;
        this.onDetected = onDetected;
    }

    /**
     * The setup for the configured path. Blocks while a detection for it runs; starts one when the
     * path changed since the last detection.
     */
    public NmapSetup current() {
        CompletableFuture<NmapSetup> detection;
        synchronized (this) {
            String path = normalise(configuredPath.get());
            if (latest == null || !path.equals(latestPath)) {
                start(path);
            }
            detection = latest;
        }
        try {
            return detection.join();
        } catch (CompletionException e) {
            LOG.log(Level.WARNING, "Looking for nmap failed", e.getCause());
            return NmapSetup.notFound();
        }
    }

    /** Looks again in the background, for example after the settings changed or nmap disappeared. */
    public synchronized void redetect() {
        start(normalise(configuredPath.get()));
    }

    /**
     * Looks again in the background when {@code path} differs from the path of the latest
     * detection, or when that detection found nothing.
     */
    public synchronized void follow(String path) {
        String wanted = normalise(path);
        boolean foundNothing = latest != null && latest.isDone() && !latest.isCompletedExceptionally()
                && latest.join().installation().isEmpty();
        if (latest == null || !wanted.equals(latestPath) || foundNothing) {
            start(wanted);
        }
    }

    private void start(String path) {
        latestPath = path;
        CompletableFuture<NmapSetup> detection =
                CompletableFuture.supplyAsync(() -> NmapSetup.detect(locator, path), background);
        latest = detection;
        detection.thenAccept(setup -> {
            synchronized (this) {
                if (latest != detection) {
                    return;
                }
                try {
                    onDetected.accept(setup);
                } catch (RuntimeException e) {
                    LOG.log(Level.WARNING, "A consumer of the nmap setup failed", e);
                }
            }
        });
    }

    private static String normalise(String path) {
        return Objects.requireNonNullElse(path, "").trim();
    }
}
