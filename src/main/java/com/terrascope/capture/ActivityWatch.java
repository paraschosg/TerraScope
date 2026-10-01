package com.terrascope.capture;

import com.terrascope.capture.CaptureDriver.LiveHandle;
import com.terrascope.core.Threads;
import com.terrascope.model.capture.CaptureInterface;
import com.terrascope.model.capture.InterfaceActivity;
import com.terrascope.service.CaptureException;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Counts the traffic of every adapter for the interface picker: each adapter is opened with a short
 * snapshot and no promiscuous mode, a thread per adapter only counts, and once per second the rates
 * go to the listener on the watch's own thread. Adapters that cannot be opened report zero.
 */
final class ActivityWatch implements AutoCloseable {

    private static final Logger LOG = System.getLogger(ActivityWatch.class.getName());

    private record Counter(String interfaceId, LiveHandle handle, Thread thread, AtomicLong packets,
                           AtomicLong bytes) {
    }

    private final List<Counter> counters = new ArrayList<>();
    private final List<String> unopened = new ArrayList<>();
    private final ScheduledExecutorService reporter =
            Executors.newSingleThreadScheduledExecutor(Threads.daemon("terrascope-activity-"));
    private boolean closed;

    ActivityWatch(CaptureDriver driver, List<CaptureInterface> interfaces, Consumer<List<InterfaceActivity>> listener) {
        for (CaptureInterface adapter : interfaces) {
            try {
                LiveHandle handle = driver.watch(adapter.id());
                AtomicLong packets = new AtomicLong();
                AtomicLong bytes = new AtomicLong();
                Thread thread = Thread.ofPlatform().daemon().name("terrascope-activity-" + adapter.name()).start(() -> {
                    try {
                        handle.loop(packet -> {
                            packets.incrementAndGet();
                            bytes.addAndGet(packet.originalLength());
                        });
                    } catch (CaptureException e) {
                        LOG.log(Level.DEBUG, "Stopped watching " + adapter.id(), e);
                    }
                });
                counters.add(new Counter(adapter.id(), handle, thread, packets, bytes));
            } catch (CaptureException | RuntimeException e) {
                unopened.add(adapter.id());
            }
        }
        long[] previous = new long[counters.size() * 2];
        long[] lastNanos = {System.nanoTime()};
        reporter.scheduleAtFixedRate(() -> {
            long now = System.nanoTime();
            double seconds = Math.max(1e-3, (now - lastNanos[0]) / 1e9);
            lastNanos[0] = now;
            List<InterfaceActivity> activity = new ArrayList<>();
            for (int i = 0; i < counters.size(); i++) {
                Counter counter = counters.get(i);
                long packets = counter.packets().get();
                long bytes = counter.bytes().get();
                activity.add(new InterfaceActivity(counter.interfaceId(), (packets - previous[2 * i]) / seconds,
                        (bytes - previous[2 * i + 1]) / seconds));
                previous[2 * i] = packets;
                previous[2 * i + 1] = bytes;
            }
            unopened.forEach(id -> activity.add(new InterfaceActivity(id, 0, 0)));
            try {
                listener.accept(List.copyOf(activity));
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Activity listener failed", e);
            }
        }, 1, 1, TimeUnit.SECONDS);
    }

    /** Stops reporting and releases every adapter. Idempotent. */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        reporter.shutdownNow();
        for (Counter counter : counters) {
            counter.handle().breakLoop();
        }
        for (Counter counter : counters) {
            try {
                counter.thread().join(2_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (!counter.thread().isAlive()) {
                counter.handle().close();
            }
        }
    }
}
