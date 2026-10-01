package com.terrascope.scan.job;

import com.terrascope.model.scan.ScanProgress;
import com.terrascope.service.ScanListener;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Delivers the calls of one job to its listener: on one background thread, one at a time, in the
 * order they were made. Thread-safe.
 *
 * <p>Nothing is delivered before {@link #open}. The scan service opens the channel as the last
 * thing before it returns the job; because it cannot observe the moment its caller stores the
 * returned job, delivery starts {@link #HANDOVER_GRACE} later. A listener that throws is logged
 * and the next call is delivered. Delivery always runs to its end, so that a job always finishes.
 */
final class ListenerChannel {

    static final Duration HANDOVER_GRACE = Duration.ofMillis(10);

    private static final Logger LOG = System.getLogger(ListenerChannel.class.getName());

    /** A queued call, or the mark that ends delivery. */
    private record Entry(Consumer<ScanListener> call, Runnable afterLastCall) {
    }

    private final ScanListener listener;
    private final LinkedBlockingQueue<Entry> entries = new LinkedBlockingQueue<>();
    private final AtomicBoolean opened = new AtomicBoolean();
    private final AtomicBoolean progressQueued = new AtomicBoolean();

    ListenerChannel(ScanListener listener) {
        this.listener = listener;
    }

    /** Starts delivery on a thread of {@code executor}. Opening twice has no effect. */
    void open(Executor executor) {
        if (opened.compareAndSet(false, true)) {
            executor.execute(this::deliver);
        }
    }

    void send(Consumer<ScanListener> call) {
        entries.add(new Entry(call, null));
    }

    /**
     * Queues a progress call unless one is already waiting. The snapshot is taken when the call
     * is delivered, so a slow listener sees fewer, fresher snapshots instead of a backlog.
     */
    void sendProgress(Supplier<ScanProgress> latest) {
        if (progressQueued.compareAndSet(false, true)) {
            send(target -> {
                progressQueued.set(false);
                target.onProgress(latest.get());
            });
        }
    }

    /** Ends delivery after what is queued; {@code afterLastCall} then runs on the delivery thread. */
    void finish(Runnable afterLastCall) {
        entries.add(new Entry(null, afterLastCall));
    }

    private void deliver() {
        boolean interrupted = false;
        try {
            Thread.sleep(HANDOVER_GRACE);
        } catch (InterruptedException e) {
            interrupted = true;
        }
        while (true) {
            Entry entry;
            try {
                entry = entries.take();
            } catch (InterruptedException e) {
                interrupted = true;
                continue;
            }
            if (entry.afterLastCall() != null) {
                entry.afterLastCall().run();
                break;
            }
            try {
                entry.call().accept(listener);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "A scan listener failed; the scan continues", e);
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
