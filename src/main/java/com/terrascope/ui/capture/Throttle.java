package com.terrascope.ui.capture;

import com.terrascope.core.Fx;
import com.terrascope.core.Threads;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * Turns a stream of "something changed" signals from any thread into at most one run of an action
 * on the JavaFX thread per interval: the packet list updates in batches of 50 ms or more, the live
 * numbers once per second. A signal that arrives while a run is pending is folded into it; one that
 * arrives during the run schedules the next. Thread-safe.
 */
final class Throttle implements AutoCloseable {

    /** Where a run is sent; the JavaFX thread in the app, a direct call in tests. */
    interface Scheduler {
        void after(long delayNanos, Runnable run);
    }

    private final long intervalNanos;
    private final Runnable action;
    private final LongSupplier clock;
    private final Scheduler scheduler;
    private final AtomicBoolean pending = new AtomicBoolean();
    private volatile long lastRun = Long.MIN_VALUE / 2;
    private volatile boolean closed;

    Throttle(long intervalMillis, Runnable fxAction) {
        this(TimeUnit.MILLISECONDS.toNanos(intervalMillis), fxAction, System::nanoTime, (delay, run) -> {
            if (delay <= 0) {
                Fx.later(run);
            } else {
                Threads.timer().schedule(() -> Fx.later(run), delay, TimeUnit.NANOSECONDS);
            }
        });
    }

    Throttle(long intervalNanos, Runnable action, LongSupplier clock, Scheduler scheduler) {
        this.intervalNanos = intervalNanos;
        this.action = action;
        this.clock = clock;
        this.scheduler = scheduler;
    }

    /** Something changed; the action will run once, soon, but not sooner than the interval allows. */
    void request() {
        if (closed || !pending.compareAndSet(false, true)) {
            return;
        }
        long delay = Math.max(0, lastRun + intervalNanos - clock.getAsLong());
        scheduler.after(delay, this::run);
    }

    private void run() {
        pending.set(false);
        lastRun = clock.getAsLong();
        if (!closed) {
            action.run();
        }
    }

    @Override
    public void close() {
        closed = true;
    }
}
