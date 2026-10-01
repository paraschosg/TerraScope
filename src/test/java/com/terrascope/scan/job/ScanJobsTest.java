package com.terrascope.scan.job;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events;
import com.terrascope.core.Threads;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanPhase;
import com.terrascope.model.scan.ScanPlan;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanProgress;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.scan.RecordingListener;
import com.terrascope.scan.spec.IpRange;
import com.terrascope.scan.spec.Ipv4;
import com.terrascope.scan.spec.PortSpec;
import com.terrascope.scan.spec.ResolvedTargets;
import com.terrascope.service.ScanException;
import com.terrascope.service.ScanJob;
import com.terrascope.service.ScanListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The job lifecycle with engines that do exactly what each test needs. */
class ScanJobsTest {

    private static final Duration PATIENCE = Duration.ofSeconds(10);

    private final EventBus events = new EventBus();
    private final List<Events.AppEvent> published = Collections.synchronizedList(new ArrayList<>());
    private final ScanJobs jobs = new ScanJobs(events, Clock.systemUTC(), Threads.io(), Threads.timer());

    {
        events.subscribe(Events.AppEvent.class, published::add);
    }

    @AfterEach
    void closeEverything() {
        jobs.close(Duration.ofSeconds(5));
        events.close();
    }

    /** An engine whose run is a lambda. */
    private interface Body {
        void run(ScanRun run) throws ScanException, InterruptedException;
    }

    private static ScanEngine engine(Body body) {
        return new ScanEngine() {
            @Override
            public ScanEngineKind kind() {
                return ScanEngineKind.BUILT_IN;
            }

            @Override
            public String version() {
                return "Test 1.0";
            }

            @Override
            public void run(ScanRun run) throws ScanException, InterruptedException {
                body.run(run);
            }
        };
    }

    static PreparedScan scan() {
        ScanRequest request = new ScanRequest("127.0.0.1", "80", ScanProfile.CUSTOM, ScanEngineKind.BUILT_IN, true,
                true, false, false, ScanTiming.POLITE, List.of(), false);
        ResolvedTargets targets = new ResolvedTargets(List.of(IpRange.single(Ipv4.parse("127.0.0.1"))), List.of(),
                java.util.Map.of());
        ScanPlan plan = new ScanPlan(1, 1, List.of(), Duration.ofSeconds(1), List.of(), List.of());
        return new PreparedScan(request, targets, PortSpec.parse("80", null), List.of(), plan);
    }

    static Host host(String address, Host.Status status, int... openPorts) {
        List<PortResult> ports = new ArrayList<>();
        for (int port : openPorts) {
            ports.add(new PortResult(port, TransportProtocol.TCP, PortState.OPEN, "syn-ack", 10, null));
        }
        return new Host(address, "ipv4", null, null, List.of(), status, "echo-reply", -1, ports, List.of(), List.of(),
                false, "java", Instant.EPOCH);
    }

    private <T extends Events.AppEvent> List<T> published(Class<T> type) {
        events.drain(PATIENCE);
        synchronized (published) {
            return published.stream().filter(type::isInstance).map(type::cast).toList();
        }
    }

    @Test
    void aCompletedJobReportsInOrderAndAnnouncesItself() throws Exception {
        RecordingListener listener = new RecordingListener();
        ScanJob job = jobs.start(scan(), engine(run -> {
            run.enter(ScanPhase.DISCOVERING, 0, 0.5, 1, "Looking");
            run.host(host("127.0.0.1", Host.Status.UP));
            run.probesDone(1);
            run.examined(1);
            run.enter(ScanPhase.SCANNING_PORTS, 0.5, 1, 1, "Ports");
            run.host(host("127.0.0.1", Host.Status.UP, 23));
            run.log("a line");
            run.warning("a warning");
        }), listener);
        ScanResult result = listener.awaitFinished(PATIENCE);
        assertSame(result, job.result().get(5, TimeUnit.SECONDS), "the future carries the listener's result");
        assertEquals(ScanState.COMPLETED, result.state());
        assertEquals(ScanState.COMPLETED, job.state());
        assertEquals(job.id(), result.jobId());
        assertEquals("Test 1.0", result.engineVersion());
        assertEquals(1, result.hostsScanned());
        assertEquals(1, result.hosts().size());
        assertEquals(1, result.openPorts());
        assertEquals(List.of("telnet-open"), result.findings().stream().map(f -> f.code()).toList());
        assertNull(result.error());

        assertFalse(listener.contractBroken.get(), listener.problems.toString());
        assertEquals(1, listener.finishedCalls.get());
        assertEquals("finished", listener.calls.getLast());
        assertEquals(2, listener.hosts.size());
        assertEquals(List.of("a warning"), listener.warnings);
        assertTrue(listener.logs.containsAll(List.of("a line", "a warning")), "a warning also goes to the log");
        ScanProgress last = listener.progress.getLast();
        assertEquals(1.0, last.fraction());
        assertEquals(ScanPhase.FINISHING, last.phase());
        assertEquals(1, last.hostsUp());
        assertEquals(1, last.openPorts());

        List<Events.AppEvent> announcements = published(Events.AppEvent.class);
        assertEquals(3, announcements.size(), announcements.toString());
        Events.ScanStarted started = (Events.ScanStarted) announcements.get(0);
        Events.HostDiscovered discovered = (Events.HostDiscovered) announcements.get(1);
        Events.ScanFinished finished = (Events.ScanFinished) announcements.get(2);
        assertEquals(job.id(), started.jobId());
        assertEquals(job.id(), discovered.jobId());
        assertEquals("127.0.0.1", discovered.host().address());
        assertSame(result, finished.result());
        assertTrue(jobs.running().isEmpty());
    }

    @Test
    void progressNeverGoesBackAndArrivesAtMostTenTimesASecond() throws Exception {
        RecordingListener listener = new RecordingListener();
        long started = System.nanoTime();
        jobs.start(scan(), engine(run -> {
            run.enter(ScanPhase.SCANNING_PORTS, 0.2, 0.8, 1_000, "");
            long end = System.nanoTime() + 1_500_000_000L;
            boolean wentBack = false;
            for (int i = 0; System.nanoTime() < end; i++) {
                run.advanceTo((i % 100) / 100.0);
                run.probesDone(1);
                if (!wentBack && System.nanoTime() > end - 700_000_000L) {
                    wentBack = true;
                    run.enter(ScanPhase.DISCOVERING, 0.0, 0.1, 0, "back to an earlier phase");
                }
                Thread.sleep(1);
            }
        }), listener);
        listener.awaitFinished(PATIENCE);
        double seconds = (System.nanoTime() - started) / 1e9;
        List<ScanProgress> progress = List.copyOf(listener.progress);
        for (int i = 1; i < progress.size(); i++) {
            assertTrue(progress.get(i).fraction() >= progress.get(i - 1).fraction(), progress.toString());
        }
        assertTrue(progress.size() >= 3, "progress was reported while the job ran: " + progress.size());
        assertTrue(progress.size() <= seconds * 10 + 3, progress.size() + " snapshots in " + seconds + " s");
        assertFalse(listener.contractBroken.get(), listener.problems.toString());
    }

    @Test
    void aFailedJobCallsOnFailedOnceRightBeforeOnFinished() throws Exception {
        RecordingListener listener = new RecordingListener();
        jobs.start(scan(), engine(run -> {
            run.host(host("127.0.0.1", Host.Status.UP, 22));
            throw new ScanException(ScanException.Kind.NEEDS_ADMINISTRATOR, "Needs rights.", "Use -sT.");
        }), listener);
        ScanResult result = listener.awaitFinished(PATIENCE);
        assertEquals(ScanState.FAILED, result.state());
        assertEquals("Needs rights.", result.error());
        assertEquals(1, result.hosts().size(), "what was found before the failure is kept");
        assertEquals(1, listener.failures.size());
        assertEquals(ScanException.Kind.NEEDS_ADMINISTRATOR, listener.failures.getFirst().kind());
        assertEquals(List.of("failed", "finished"), listener.calls.subList(listener.calls.size() - 2, listener.calls.size()));
    }

    @Test
    void anEngineThatBreaksFailsTheJobCalmly() throws Exception {
        RecordingListener listener = new RecordingListener();
        jobs.start(scan(), engine(run -> {
            throw new IllegalStateException("bug");
        }), listener);
        ScanResult result = listener.awaitFinished(PATIENCE);
        assertEquals(ScanState.FAILED, result.state());
        assertEquals(ScanException.Kind.ENGINE_FAILED, listener.failures.getFirst().kind());
        assertEquals(listener.failures.getFirst().getMessage(), result.error());
    }

    @Test
    void cancellingStopsABlockedEngineAndRunsItsStopActions() throws Exception {
        RecordingListener listener = new RecordingListener();
        AtomicBoolean stopActionRan = new AtomicBoolean();
        CountDownLatch running = new CountDownLatch(1);
        ScanJob job = jobs.start(scan(), engine(run -> {
            run.onCancel(() -> stopActionRan.set(true));
            run.host(host("127.0.0.1", Host.Status.UP));
            running.countDown();
            Thread.sleep(60_000);
        }), listener);
        assertTrue(running.await(5, TimeUnit.SECONDS));
        long cancelled = System.nanoTime();
        job.cancel();
        job.cancel();
        ScanResult result = listener.awaitFinished(PATIENCE);
        assertTrue((System.nanoTime() - cancelled) / 1_000_000 < 2_000, "the job ends shortly after cancel()");
        assertEquals(ScanState.CANCELLED, result.state());
        assertTrue(stopActionRan.get());
        assertEquals(1, result.hosts().size());
        assertTrue(listener.failures.isEmpty());
        assertEquals(1, published(Events.ScanFinished.class).size());
        AtomicBoolean late = new AtomicBoolean();
        RecordingListener unused = new RecordingListener();
        ScanJob next = jobs.start(scan(), engine(run -> run.onCancel(() -> late.set(true))), unused);
        next.result().get(5, TimeUnit.SECONDS);
        next.cancel();
        assertFalse(late.get(), "cancelling a finished job does nothing");
    }

    @Test
    void cancelRacingWithCompletionEndsEveryJobExactlyOnce() throws Exception {
        for (int i = 0; i < 100; i++) {
            RecordingListener listener = new RecordingListener();
            ScanJob job = jobs.start(scan(), engine(run -> run.host(host("127.0.0.1", Host.Status.UP))), listener);
            job.cancel();
            ScanResult result = listener.awaitFinished(PATIENCE);
            assertTrue(result.state() == ScanState.CANCELLED || result.state() == ScanState.COMPLETED);
            assertEquals(result, job.result().get(5, TimeUnit.SECONDS));
            assertEquals(result.state(), job.state());
            Thread.sleep(5);
            assertEquals(1, listener.finishedCalls.get());
            assertFalse(listener.contractBroken.get(), listener.problems.toString());
        }
        assertEquals(100, published(Events.ScanFinished.class).size());
        assertEquals(100, published(Events.ScanStarted.class).size());
    }

    @Test
    void oneJobAtATime() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        RecordingListener first = new RecordingListener();
        ScanJob running = jobs.start(scan(), engine(run -> release.await()), first);
        assertSame(running, jobs.running().orElseThrow());
        ScanException refused = assertThrows(ScanException.class,
                () -> jobs.start(scan(), engine(run -> { }), new RecordingListener()));
        assertEquals(ScanException.Kind.ALREADY_RUNNING, refused.kind());
        assertThrows(ScanException.class, jobs::requireIdle);
        assertEquals(ScanState.RUNNING, running.state(), "the running job is not affected");
        release.countDown();
        first.awaitFinished(PATIENCE);
        RecordingListener second = new RecordingListener();
        jobs.start(scan(), engine(run -> { }), second);
        assertEquals(ScanState.COMPLETED, second.awaitFinished(PATIENCE).state());
    }

    @Test
    void theNextJobCanStartWhileTheListenerStillHearsAboutTheLastOne() throws Exception {
        CountDownLatch listenerHeld = new CountDownLatch(1);
        CountDownLatch releaseListener = new CountDownLatch(1);
        ScanListener slow = new ScanListener() {
            @Override
            public void onFinished(ScanResult result) {
                listenerHeld.countDown();
                try {
                    releaseListener.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        jobs.start(scan(), engine(run -> { }), slow);
        assertTrue(listenerHeld.await(5, TimeUnit.SECONDS));
        RecordingListener next = new RecordingListener();
        jobs.start(scan(), engine(run -> { }), next);
        assertEquals(ScanState.COMPLETED, next.awaitFinished(PATIENCE).state());
        releaseListener.countDown();
    }

    @Test
    void aListenerThatThrowsDoesNotStopTheJob() throws Exception {
        AtomicBoolean finishedCalled = new AtomicBoolean();
        ScanListener hostile = new ScanListener() {
            @Override
            public void onProgress(ScanProgress progress) {
                throw new IllegalStateException("progress");
            }

            @Override
            public void onHost(Host host) {
                throw new IllegalStateException("host");
            }

            @Override
            public void onLog(String line) {
                throw new IllegalStateException("log");
            }

            @Override
            public void onFinished(ScanResult result) {
                finishedCalled.set(true);
                throw new IllegalStateException("finished");
            }
        };
        ScanJob job = jobs.start(scan(), engine(run -> {
            run.host(host("127.0.0.1", Host.Status.UP));
            run.log("x");
            Thread.sleep(300);
        }), hostile);
        assertEquals(ScanState.COMPLETED, job.result().get(10, TimeUnit.SECONDS).state());
        assertTrue(finishedCalled.get());
        assertEquals(1, published(Events.ScanFinished.class).size());
    }

    @Test
    void reportsAfterTheEndAreDropped() throws Exception {
        AtomicReference<ScanRun> leaked = new AtomicReference<>();
        RecordingListener listener = new RecordingListener();
        jobs.start(scan(), engine(leaked::set), listener);
        listener.awaitFinished(PATIENCE);
        leaked.get().host(host("127.0.0.1", Host.Status.UP, 80));
        leaked.get().log("too late");
        leaked.get().warning("too late");
        Thread.sleep(200);
        assertFalse(listener.contractBroken.get(), listener.problems.toString());
        assertTrue(listener.hosts.isEmpty());
        assertTrue(published(Events.HostDiscovered.class).isEmpty());
    }

    @Test
    void theListenerHearsNothingBeforeStartReturned() throws Exception {
        AtomicReference<ScanJob> handedOut = new AtomicReference<>();
        AtomicBoolean early = new AtomicBoolean();
        RecordingListener listener = new RecordingListener() {
            @Override
            public void onHost(Host host) {
                early.compareAndSet(false, handedOut.get() == null);
                super.onHost(host);
            }
        };
        handedOut.set(jobs.start(scan(), engine(run -> run.host(host("127.0.0.1", Host.Status.UP))), listener));
        listener.awaitFinished(PATIENCE);
        assertFalse(early.get());
    }

    @Test
    void aHostIsAnnouncedOnceWhenItIsFirstKnownToBeUp() throws Exception {
        RecordingListener listener = new RecordingListener();
        jobs.start(scan(), engine(run -> {
            run.host(host("127.0.0.1", Host.Status.UNKNOWN));
            run.host(host("127.0.0.1", Host.Status.UP));
            run.host(host("127.0.0.1", Host.Status.UP, 80));
            run.host(host("::1", Host.Status.UNKNOWN));
        }), listener);
        ScanResult result = listener.awaitFinished(PATIENCE);
        List<Events.HostDiscovered> discovered = published(Events.HostDiscovered.class);
        assertEquals(1, discovered.size());
        assertEquals(Host.Status.UP, discovered.getFirst().host().status());
        assertEquals(List.of("127.0.0.1", "::1"), result.hosts().stream().map(Host::address).toList());
        assertEquals(1, result.hostsUp());
    }

    @Test
    void closeCancelsTheRunningJobAndRefusesNewOnes() throws Exception {
        RecordingListener listener = new RecordingListener();
        jobs.start(scan(), engine(run -> Thread.sleep(60_000)), listener);
        jobs.close(Duration.ofSeconds(5));
        assertEquals(ScanState.CANCELLED, listener.awaitFinished(PATIENCE).state());
        ScanException refused = assertThrows(ScanException.class,
                () -> jobs.start(scan(), engine(run -> { }), new RecordingListener()));
        assertEquals(ScanException.Kind.ENGINE_UNAVAILABLE, refused.kind());
        jobs.close(Duration.ofSeconds(1));
    }
}
