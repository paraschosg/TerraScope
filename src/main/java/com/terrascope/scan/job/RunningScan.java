package com.terrascope.scan.job;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events;
import com.terrascope.model.scan.Finding;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.ScanPhase;
import com.terrascope.model.scan.ScanProgress;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.scan.findings.FindingRules;
import com.terrascope.scan.spec.Addresses;
import com.terrascope.service.ScanException;
import com.terrascope.service.ScanJob;
import com.terrascope.service.ScanListener;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One scan job: the {@link ScanJob} its caller holds and the {@link ScanRun} its engine reports
 * through. Thread-safe.
 *
 * <p>The job ends in this order, whatever the outcome: the state becomes final and the service
 * is free for the next job; the listener receives the last progress, {@code onFailed} when the
 * job failed, and {@code onFinished}; {@code ScanFinished} is published; {@link #result()}
 * completes. Whoever waits for the result therefore finds the listener and the event bus done.
 */
final class RunningScan implements ScanJob, ScanRun {

    /** Progress reaches the listener at most this often. */
    static final Duration PROGRESS_INTERVAL = Duration.ofMillis(100);
    /** While nothing else changes, progress is still sent this often, for the elapsed time. */
    static final Duration ELAPSED_INTERVAL = Duration.ofSeconds(1);

    private static final Logger LOG = System.getLogger(RunningScan.class.getName());

    private final String id = UUID.randomUUID().toString();
    private final PreparedScan scan;
    private final ScanEngine engine;
    private final ListenerChannel channel;
    private final EventBus events;
    private final Clock clock;
    private final Instant startedAt;
    private final ProgressTracker progress;
    private final CompletableFuture<ScanResult> result = new CompletableFuture<>();
    private final AtomicBoolean cancelRequested = new AtomicBoolean();
    private final AtomicLong examined = new AtomicLong();

    private final Object lock = new Object();
    private final TreeMap<String, Host> hosts = new TreeMap<>(Addresses.BY_VALUE);
    private final Set<String> announced = new HashSet<>();
    private final List<Runnable> cancelActions = new ArrayList<>();
    private boolean ended;
    private int hostsUp;
    private int openPorts;

    private volatile ScanState state = ScanState.RUNNING;
    private volatile Thread engineThread;
    private volatile Executor executor;
    private volatile ScanProgress lastSent;

    RunningScan(PreparedScan scan, ScanEngine engine, ScanListener listener, EventBus events, Clock clock) {
        this.scan = scan;
        this.engine = engine;
        this.channel = new ListenerChannel(listener);
        this.events = events;
        this.clock = clock;
        this.startedAt = clock.instant();
        this.progress = new ProgressTracker(scan.plan().hostCount(), System::nanoTime);
    }

    Instant startedAt() {
        return startedAt;
    }

    /**
     * Starts the engine and opens the channel to the listener. Call as the last thing before the
     * job is handed to its caller.
     *
     * @param whenEnded runs when the state has become final, before the listener hears of it
     */
    void start(Executor onExecutor, ScheduledExecutorService timer, Runnable whenEnded) {
        executor = onExecutor;
        onExecutor.execute(() -> runEngine(timer, whenEnded));
        channel.open(onExecutor);
    }

    private void runEngine(ScheduledExecutorService timer, Runnable whenEnded) {
        engineThread = Thread.currentThread();
        ScheduledFuture<?> ticker = timer.scheduleAtFixedRate(this::sendProgressIfChanged,
                PROGRESS_INTERVAL.toMillis(), PROGRESS_INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
        ScanException failure = null;
        try {
            if (!cancelRequested.get()) {
                engine.run(this);
            }
        } catch (ScanException e) {
            failure = e;
        } catch (InterruptedException e) {
            failure = new ScanException(ScanException.Kind.ENGINE_FAILED, "The scan was interrupted.",
                    "Start the scan again.", e);
        } catch (RuntimeException e) {
            LOG.log(Level.ERROR, "The " + engine.kind().label() + " engine failed", e);
            failure = new ScanException(ScanException.Kind.ENGINE_FAILED,
                    "The scan stopped because of an internal error.",
                    "Start the scan again. What was found until then has been kept.", e);
        } finally {
            ticker.cancel(false);
            engineThread = null;
        }
        end(failure, whenEnded);
    }

    private void end(ScanException failure, Runnable whenEnded) {
        ScanState outcome = cancelRequested.get() ? ScanState.CANCELLED
                : failure != null ? ScanState.FAILED : ScanState.COMPLETED;
        List<Host> found;
        synchronized (lock) {
            ended = true;
            found = List.copyOf(hosts.values());
        }
        Instant finishedAt = clock.instant();
        List<Finding> findings = FindingRules.evaluate(found, finishedAt);
        progress.end(outcome == ScanState.COMPLETED, switch (outcome) {
            case CANCELLED -> "Stopped";
            case FAILED -> "Failed";
            default -> "Done";
        });
        ScanProgress last = progress.snapshot();
        ScanResult outcomeResult = new ScanResult(id, scan.request(), outcome, startedAt, finishedAt, found, findings,
                examined.get(), engine.version(), outcome == ScanState.FAILED ? failure.getMessage() : null);

        state = outcome;
        whenEnded.run();
        channel.send(listener -> listener.onProgress(last));
        if (outcome == ScanState.FAILED) {
            channel.send(listener -> listener.onLog(failure.getMessage()));
            channel.send(listener -> listener.onFailed(failure));
        }
        channel.send(listener -> listener.onFinished(outcomeResult));
        channel.finish(() -> {
            events.publish(new Events.ScanFinished(id, outcomeResult));
            result.complete(outcomeResult);
        });
    }

    private void sendProgressIfChanged() {
        ScanProgress current = progress.snapshot();
        ScanProgress previous = lastSent;
        boolean changed = previous == null || previous.phase() != current.phase()
                || previous.fraction() != current.fraction() || previous.probesDone() != current.probesDone()
                || previous.hostsUp() != current.hostsUp() || previous.openPorts() != current.openPorts()
                || !previous.message().equals(current.message());
        boolean clockMovedOn = previous != null
                && current.elapsed().minus(previous.elapsed()).compareTo(ELAPSED_INTERVAL) >= 0;
        if ((changed || clockMovedOn) && !state.finished()) {
            lastSent = current;
            channel.sendProgress(progress::snapshot);
        }
    }

    // ScanJob

    @Override
    public String id() {
        return id;
    }

    @Override
    public ScanRequest request() {
        return scan.request();
    }

    @Override
    public ScanState state() {
        return state;
    }

    @Override
    public ScanProgress progress() {
        return progress.snapshot();
    }

    @Override
    public void cancel() {
        if (state.finished() || !cancelRequested.compareAndSet(false, true)) {
            return;
        }
        List<Runnable> actions;
        synchronized (lock) {
            actions = List.copyOf(cancelActions);
        }
        Executor runner = executor;
        if (runner != null) {
            runner.execute(() -> stopEngine(actions));
        }
    }

    private void stopEngine(List<Runnable> actions) {
        actions.forEach(RunningScan::runSafely);
        Thread thread = engineThread;
        if (thread != null) {
            thread.interrupt();
        }
    }

    private static void runSafely(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Stopping a scan did not go cleanly", e);
        }
    }

    @Override
    public CompletableFuture<ScanResult> result() {
        return result;
    }

    // ScanRun

    @Override
    public String jobId() {
        return id;
    }

    @Override
    public PreparedScan scan() {
        return scan;
    }

    @Override
    public boolean cancelled() {
        return cancelRequested.get();
    }

    @Override
    public void onCancel(Runnable action) {
        synchronized (lock) {
            if (!cancelRequested.get()) {
                cancelActions.add(action);
                return;
            }
        }
        runSafely(action);
    }

    @Override
    public void enter(ScanPhase phase, double fromFraction, double toFraction, long probesTotal, String message) {
        progress.enter(phase, fromFraction, toFraction, probesTotal, message);
    }

    @Override
    public void probesDone(long count) {
        progress.probesDone(count);
    }

    @Override
    public void advanceTo(double phaseFraction) {
        progress.advanceTo(phaseFraction);
    }

    @Override
    public void examined(long addresses) {
        examined.accumulateAndGet(addresses, Math::max);
    }

    @Override
    public void host(Host snapshot) {
        synchronized (lock) {
            if (ended) {
                return;
            }
            Host previous = hosts.put(snapshot.address(), snapshot);
            hostsUp += upCount(snapshot) - upCount(previous);
            openPorts += snapshot.openPortCount() - (previous == null ? 0 : previous.openPortCount());
            progress.found(hostsUp, openPorts);
            if (snapshot.status() == Host.Status.UP && announced.add(snapshot.address())) {
                events.publish(new Events.HostDiscovered(id, snapshot));
            }
            channel.send(listener -> listener.onHost(snapshot));
        }
    }

    private static int upCount(Host host) {
        return host != null && host.status() == Host.Status.UP ? 1 : 0;
    }

    @Override
    public void log(String line) {
        synchronized (lock) {
            if (!ended) {
                channel.send(listener -> listener.onLog(line));
            }
        }
    }

    @Override
    public void warning(String message) {
        synchronized (lock) {
            if (!ended) {
                channel.send(listener -> listener.onWarning(message));
                channel.send(listener -> listener.onLog(message));
            }
        }
    }
}
