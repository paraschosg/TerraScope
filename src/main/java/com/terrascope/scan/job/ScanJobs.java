package com.terrascope.scan.job;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events;
import com.terrascope.service.ScanException;
import com.terrascope.service.ScanJob;
import com.terrascope.service.ScanListener;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Runs one scan job at a time. Thread-safe.
 *
 * <p>A job occupies the slot from the moment it is created until its state is final; a job whose
 * listener is still hearing about its end no longer blocks the next one. {@code ScanStarted} is
 * published before the engine starts, so it precedes every {@code HostDiscovered} of the job.
 */
public final class ScanJobs implements AutoCloseable {

    private final EventBus events;
    private final Clock clock;
    private final Executor executor;
    private final ScheduledExecutorService timer;
    private RunningScan running;
    private boolean closed;

    /**
     * @param executor runs the engines and the listener deliveries; one thread per task
     * @param timer    paces progress reports
     */
    public ScanJobs(EventBus events, Clock clock, Executor executor, ScheduledExecutorService timer) {
        this.events = events;
        this.clock = clock;
        this.executor = executor;
        this.timer = timer;
    }

    /**
     * Creates the job and starts its engine. Returns at once.
     *
     * @throws ScanException ALREADY_RUNNING when another job is running; that job is not affected.
     *                       ENGINE_UNAVAILABLE after {@link #close()}
     */
    public ScanJob start(PreparedScan scan, ScanEngine engine, ScanListener listener) throws ScanException {
        RunningScan job;
        synchronized (this) {
            if (closed) {
                throw new ScanException(ScanException.Kind.ENGINE_UNAVAILABLE, "TerraScope is shutting down.",
                        "");
            }
            if (running != null) {
                throw alreadyRunning();
            }
            job = new RunningScan(scan, engine, listener == null ? new ScanListener() { } : listener, events, clock);
            running = job;
        }
        events.publish(new Events.ScanStarted(job.id(), scan.request(), job.startedAt()));
        job.start(executor, timer, () -> release(job));
        return job;
    }

    /** Fails fast before the slow part of starting, when a job is running already. */
    public synchronized void requireIdle() throws ScanException {
        if (running != null) {
            throw alreadyRunning();
        }
    }

    public synchronized Optional<ScanJob> running() {
        return Optional.ofNullable(running);
    }

    /** Asks the running job, if any, to stop. */
    public void cancelRunning() {
        running().ifPresent(ScanJob::cancel);
    }

    private synchronized void release(RunningScan job) {
        if (running == job) {
            running = null;
        }
    }

    private static ScanException alreadyRunning() {
        return new ScanException(ScanException.Kind.ALREADY_RUNNING, "Another scan is running.",
                "Wait until it finishes, or stop it first.");
    }

    /**
     * Refuses new jobs, cancels the running one and waits up to {@code patience} for it to end, so
     * that nothing it started outlives the call. Idempotent.
     */
    public void close(Duration patience) {
        Optional<ScanJob> job;
        synchronized (this) {
            closed = true;
            job = Optional.ofNullable(running);
        }
        job.ifPresent(ScanJob::cancel);
        job.ifPresent(stopping -> {
            try {
                stopping.result().get(patience.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException | TimeoutException e) {
                // The job was asked to stop; what it holds is released when its engine returns.
            }
        });
    }

    @Override
    public void close() {
        close(Duration.ofSeconds(5));
    }
}
