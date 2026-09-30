package com.terrascope.demo;

import com.terrascope.core.Threads;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * The clock and the simulation thread of the sample services. Everything the sample services
 * simulate (scan jobs, captures, activity meters) runs as tasks of one {@code SampleTime}, in order,
 * one at a time; listener calls therefore never overlap.
 *
 * <p>Two kinds exist:
 * <ul>
 *   <li>a <em>running</em> time ({@link #system()}, {@link #startingAt}) advances with the wall
 *       clock and runs tasks on its own daemon thread "terrascope-sample";</li>
 *   <li>a <em>manual</em> time ({@link #manual}) stands still until {@link #advance} moves it; due
 *       tasks then run on the thread that called {@code advance}, in time order. Tests and the
 *       screenshot harness use it to show a scan half-way through or a capture after five seconds,
 *       reproducibly and without waiting.</li>
 * </ul>
 * Thread-safe.
 */
public final class SampleTime {

    /**
     * The moment the reproducible sample world is built around: Wednesday 30 September 2026,
     * 10:41 in Central Europe.
     */
    public static final Instant REFERENCE = Instant.parse("2026-09-30T08:41:00Z");

    private static final Logger LOG = System.getLogger(SampleTime.class.getName());

    /** Something scheduled; cancelling twice is harmless. */
    public interface Handle {
        void cancel();
    }

    private final boolean manual;
    private final Instant origin;
    private final long originNanoTime;
    private final ScheduledExecutorService executor;
    private final Object lock = new Object();

    // Manual time only.
    private Instant manualNow;
    private final PriorityQueue<ManualTask> due = new PriorityQueue<>();
    private final ArrayDeque<Runnable> inline = new ArrayDeque<>();
    private boolean draining;
    private long sequence;

    private SampleTime(boolean manual, Instant origin) {
        this.manual = manual;
        this.origin = origin;
        this.originNanoTime = System.nanoTime();
        this.manualNow = origin;
        this.executor = manual ? null : Executors.newSingleThreadScheduledExecutor(Threads.daemon("terrascope-sample-"));
    }

    /** Wall-clock time; tasks run on a daemon thread. */
    public static SampleTime system() {
        return new SampleTime(false, Instant.now());
    }

    /** Starts at {@code start} and then runs like the wall clock. Tasks run on a daemon thread. */
    public static SampleTime startingAt(Instant start) {
        return new SampleTime(false, Objects.requireNonNull(start));
    }

    /** Stands still at {@code start} until {@link #advance} is called. */
    public static SampleTime manual(Instant start) {
        return new SampleTime(true, Objects.requireNonNull(start));
    }

    public boolean isManual() {
        return manual;
    }

    public Instant now() {
        if (manual) {
            synchronized (lock) {
                return manualNow;
            }
        }
        return origin.plusNanos(System.nanoTime() - originNanoTime);
    }

    /** {@link #now()} as nanoseconds since the epoch, the base of packet timestamps. */
    public long nowNanos() {
        Instant now = now();
        return now.getEpochSecond() * 1_000_000_000L + now.getNano();
    }

    /**
     * Moves a manual time forward and runs every task that falls due, in time order, on the calling
     * thread. Periodic tasks run once per period passed. Must not be called from inside a task.
     *
     * @throws IllegalStateException for a running time
     */
    public void advance(Duration amount) {
        if (!manual) {
            throw new IllegalStateException("Only a manual sample time can be advanced");
        }
        if (amount.isNegative()) {
            throw new IllegalArgumentException("Time does not run backwards");
        }
        Instant target;
        synchronized (lock) {
            target = manualNow.plus(amount);
        }
        while (true) {
            ManualTask next;
            synchronized (lock) {
                next = due.peek();
                if (next == null || next.at.isAfter(target)) {
                    manualNow = target;
                    break;
                }
                due.poll();
                if (next.at.isAfter(manualNow)) {
                    manualNow = next.at;
                }
            }
            if (!next.cancelled) {
                execute(next.task);
                if (next.period != null && !next.cancelled) {
                    synchronized (lock) {
                        next.at = next.at.plus(next.period);
                        next.order = sequence++;
                        due.add(next);
                    }
                }
            }
        }
        drainInline();
    }

    /**
     * Runs the task on the simulation thread. For a manual time it runs on the calling thread,
     * after the task that is running now if called from inside one.
     */
    void execute(Runnable task) {
        if (!manual) {
            executor.execute(guarded(task));
            return;
        }
        synchronized (lock) {
            inline.add(task);
            if (draining) {
                return;
            }
        }
        drainInline();
    }

    /** Runs the task on the simulation thread and waits for it; inline when already there. */
    void executeAndWait(Runnable task) {
        if (manual) {
            boolean inside;
            synchronized (lock) {
                inside = draining;
            }
            if (inside) {
                run(task);
            } else {
                execute(task);
            }
            return;
        }
        if (isSimulationThread()) {
            run(task);
            return;
        }
        Future<?> done = executor.submit(guarded(task));
        try {
            done.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            LOG.log(Level.WARNING, "Sample task failed", e.getCause());
        }
    }

    /** Runs once after the delay. */
    Handle schedule(Duration delay, Runnable task) {
        return schedule(delay, null, task);
    }

    /** Runs every period, the first time after one period. */
    Handle every(Duration period, Runnable task) {
        return schedule(period, period, task);
    }

    /**
     * Work that may take a while (filtering thousands of packets): on a CPU thread for a running
     * time, inline for a manual one.
     */
    void background(Runnable task) {
        if (manual) {
            run(task);
        } else {
            Threads.cpu().execute(guarded(task));
        }
    }

    private Handle schedule(Duration delay, Duration period, Runnable task) {
        if (!manual) {
            long first = Math.max(0, delay.toNanos());
            ScheduledFuture<?> future = period == null
                    ? executor.schedule(guarded(task), first, TimeUnit.NANOSECONDS)
                    : executor.scheduleAtFixedRate(guarded(task), first, period.toNanos(), TimeUnit.NANOSECONDS);
            return () -> future.cancel(false);
        }
        ManualTask scheduled;
        synchronized (lock) {
            scheduled = new ManualTask(manualNow.plus(delay), period, task, sequence++);
            due.add(scheduled);
        }
        return () -> {
            scheduled.cancelled = true;
            synchronized (lock) {
                due.remove(scheduled);
            }
        };
    }

    private boolean isSimulationThread() {
        return Thread.currentThread().getName().startsWith("terrascope-sample-");
    }

    private void drainInline() {
        synchronized (lock) {
            if (draining) {
                return;
            }
            draining = true;
        }
        try {
            while (true) {
                Runnable next;
                synchronized (lock) {
                    next = inline.poll();
                    if (next == null) {
                        return;
                    }
                }
                run(next);
            }
        } finally {
            synchronized (lock) {
                draining = false;
            }
        }
    }

    private static void run(Runnable task) {
        try {
            task.run();
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Sample task failed", e);
        }
    }

    private static Runnable guarded(Runnable task) {
        return () -> run(task);
    }

    private static final class ManualTask implements Comparable<ManualTask> {
        Instant at;
        final Duration period;
        final Runnable task;
        long order;
        volatile boolean cancelled;

        ManualTask(Instant at, Duration period, Runnable task, long order) {
            this.at = at;
            this.period = period;
            this.task = task;
            this.order = order;
        }

        @Override
        public int compareTo(ManualTask other) {
            int byTime = at.compareTo(other.at);
            return byTime != 0 ? byTime : Long.compare(order, other.order);
        }
    }
}
