package com.terrascope.demo;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.CaptureSaved;
import com.terrascope.core.Events.CaptureStarted;
import com.terrascope.core.Events.CaptureStopped;
import com.terrascope.core.Events.TrafficTick;
import com.terrascope.model.capture.CaptureOptions;
import com.terrascope.model.capture.CaptureStats;
import com.terrascope.model.capture.CaptureStopReason;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.capture.FlowSample;
import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.service.CaptureAnalysis;
import com.terrascope.service.CaptureException;
import com.terrascope.service.CaptureException.Kind;
import com.terrascope.service.CaptureListener;
import com.terrascope.service.CaptureSession;
import com.terrascope.service.PacketStore;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A sample capture session: a live capture fed by {@link SampleTraffic} as sample time passes, or
 * an opened file read in the background. All simulation and every listener call run as tasks of
 * the sample time, so listener calls never overlap. Thread-safe.
 */
final class SampleCaptureSession implements CaptureSession {

    private static final Logger LOG = System.getLogger(SampleCaptureSession.class.getName());
    private static final Duration TICK = Duration.ofMillis(50);
    private static final long TRAFFIC_TICK_NANOS = 200_000_000L;
    private static final long STATS_NANOS = 1_000_000_000L;
    private static final int FILE_CHUNK = 1_000;

    private final String id = UUID.randomUUID().toString();
    private final String sourceName;
    private final boolean live;
    private final CaptureOptions options;
    private final CaptureFilter captureFilter;
    private final SampleTraffic traffic;
    private final List<PcapFiles.Packet> filePackets;
    private final CaptureListener listener;
    private final EventBus events;
    private final SampleTime time;
    private final Consumer<SampleCaptureSession> onClosed;
    private final Instant startedAt;
    private final long startNanos;
    private final SamplePacketStore store;
    private final SampleAnalysis analysis;
    private final Object lock = new Object();
    private final ArrayDeque<long[]> recent = new ArrayDeque<>();
    private final Map<String, long[]> flows = new LinkedHashMap<>();
    private final Map<String, ProtocolFamily> flowFamilies = new LinkedHashMap<>();

    private SampleTraffic.Frame waiting;
    private SampleTime.Handle ticker;
    private volatile boolean running = true;
    private volatile boolean closed;
    private volatile Path file;
    private volatile String savedFile;
    private Instant stoppedAt;
    private CaptureStopReason stopReason;
    private long lastTrafficTick;
    private long lastStats;

    private SampleCaptureSession(String sourceName, CaptureOptions options, CaptureFilter captureFilter,
                                 SampleTraffic traffic, List<PcapFiles.Packet> filePackets, Path file,
                                 CaptureListener listener, EventBus events, SampleTime time,
                                 Consumer<SampleCaptureSession> onClosed) {
        this.sourceName = sourceName;
        this.live = options != null;
        this.options = options;
        this.captureFilter = captureFilter;
        this.traffic = traffic;
        this.filePackets = filePackets;
        this.file = file;
        this.listener = listener == null ? new CaptureListener() { } : listener;
        this.events = events;
        this.time = time;
        this.onClosed = onClosed;
        this.startedAt = time.now();
        this.startNanos = time.nowNanos();
        this.store = new SamplePacketStore(time);
        this.analysis = new SampleAnalysis(store, this::summaryNow);
        this.lastTrafficTick = startNanos;
        this.lastStats = startNanos;
    }

    /** Starts a live capture; the first packets arrive one tick later. */
    static SampleCaptureSession live(String sourceName, CaptureOptions options, CaptureFilter captureFilter,
                                     SampleTraffic.Profile profile, long seed, CaptureListener listener,
                                     EventBus events, SampleTime time, Consumer<SampleCaptureSession> onClosed) {
        long start = time.nowNanos();
        SampleTraffic traffic = profile == null ? null : new SampleTraffic(seed, start, profile);
        SampleCaptureSession session = new SampleCaptureSession(sourceName, options, captureFilter, traffic, null,
                null, listener, events, time, onClosed);
        events.publish(new CaptureStarted(session.id, sourceName, options, session.startedAt));
        session.ticker = time.every(TICK, session::tick);
        return session;
    }

    /** Opens packets read from a file; they are handed over right after this returns. */
    static SampleCaptureSession file(Path file, List<PcapFiles.Packet> packets, CaptureListener listener,
                                     EventBus events, SampleTime time, Consumer<SampleCaptureSession> onClosed) {
        Path name = file.getFileName();
        SampleCaptureSession session = new SampleCaptureSession(name == null ? file.toString() : name.toString(),
                null, null, null, packets, file, listener, events, time, onClosed);
        events.publish(new CaptureStarted(session.id, session.sourceName, null, session.startedAt));
        time.schedule(Duration.ZERO, session::readFile);
        return session;
    }

    // Simulation -------------------------------------------------------------------------------

    private void tick() {
        if (!running) {
            return;
        }
        long now = time.nowNanos();
        long limitNanos = options.maxDuration() == null ? Long.MAX_VALUE
                : startNanos + options.maxDuration().toNanos();
        long until = Math.min(now, limitNanos);
        List<PcapFiles.Packet> batch = new ArrayList<>();
        boolean full = false;
        if (traffic != null) {
            long room = options.maxPackets() - store.size();
            while (room > 0) {
                if (waiting == null) {
                    waiting = traffic.next();
                }
                if (waiting.timestampNanos() > until) {
                    break;
                }
                SampleTraffic.Frame frame = waiting;
                waiting = null;
                byte[] bytes = frame.bytes();
                Dissection d = PacketDissector.dissect(bytes, bytes.length, null, false);
                if (!captureFilter.matches(d)) {
                    continue;
                }
                int kept = Math.min(bytes.length, options.snapLength());
                byte[] stored = kept == bytes.length ? bytes : java.util.Arrays.copyOf(bytes, kept);
                batch.add(new PcapFiles.Packet(frame.timestampNanos(), stored, bytes.length));
                remember(d, bytes.length);
                room--;
            }
            full = room <= 0;
        }
        if (!batch.isEmpty()) {
            int size = store.append(batch);
            long bytes = 0;
            for (PcapFiles.Packet packet : batch) {
                bytes += packet.originalLength();
            }
            synchronized (lock) {
                recent.addLast(new long[] {now, batch.size(), bytes});
            }
            call(() -> listener.onPackets(size));
        }
        if (now - lastTrafficTick >= TRAFFIC_TICK_NANOS) {
            publishTraffic(now);
        }
        if (now - lastStats >= STATS_NANOS) {
            lastStats = now;
            CaptureStats stats = stats();
            call(() -> listener.onStats(stats));
        }
        if (full || now >= limitNanos) {
            finish(CaptureStopReason.LIMIT_REACHED);
        }
    }

    private void readFile() {
        for (int from = 0; from < filePackets.size() && running; from += FILE_CHUNK) {
            int size = store.append(filePackets.subList(from, Math.min(filePackets.size(), from + FILE_CHUNK)));
            call(() -> listener.onPackets(size));
        }
        if (running) {
            finish(CaptureStopReason.END_OF_FILE);
        }
    }

    private void remember(Dissection d, int length) {
        String source = d.source();
        String destination = d.destination();
        if (source.isEmpty() || destination.isEmpty()) {
            return;
        }
        String key = source + "|" + destination + "|" + d.kind.family();
        long[] sum = flows.computeIfAbsent(key, ignored -> new long[2]);
        sum[0]++;
        sum[1] += length;
        flowFamilies.putIfAbsent(key, d.kind.family());
    }

    private void publishTraffic(long now) {
        lastTrafficTick = now;
        if (flows.isEmpty()) {
            return;
        }
        List<FlowSample> samples = new ArrayList<>(flows.size());
        for (Map.Entry<String, long[]> flow : flows.entrySet()) {
            String[] parts = flow.getKey().split("\\|", 3);
            samples.add(new FlowSample(parts[0], parts[1], flowFamilies.get(flow.getKey()), (int) flow.getValue()[0],
                    flow.getValue()[1]));
        }
        flows.clear();
        flowFamilies.clear();
        events.publish(new TrafficTick(id, TrafficStatistics.instant(now), samples));
    }

    /** Ends the capture: runs on the simulation thread. */
    private void finish(CaptureStopReason reason) {
        if (!running) {
            return;
        }
        running = false;
        if (ticker != null) {
            ticker.cancel();
        }
        if (live) {
            publishTraffic(time.nowNanos());
        }
        synchronized (lock) {
            stoppedAt = time.now();
            stopReason = reason;
        }
        events.publish(new CaptureStopped(id, summaryNow()));
        call(() -> listener.onStopped(reason, null));
    }

    private void call(Runnable listenerCall) {
        try {
            listenerCall.run();
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Capture listener failed", e);
        }
    }

    private CaptureSummary summaryNow() {
        Instant end;
        CaptureStopReason reason;
        synchronized (lock) {
            end = stoppedAt != null ? stoppedAt : time.now();
            reason = stopReason;
        }
        return store.withStatistics(statistics -> statistics.toSummary(id, sourceName, live,
                live ? options.captureFilter() : "", startedAt, end, 0, savedFile, reason));
    }

    // CaptureSession ---------------------------------------------------------------------------

    @Override
    public String id() {
        return id;
    }

    @Override
    public String sourceName() {
        return sourceName;
    }

    @Override
    public boolean live() {
        return live;
    }

    @Override
    public Optional<CaptureOptions> options() {
        return Optional.ofNullable(options);
    }

    @Override
    public Optional<Path> file() {
        return Optional.ofNullable(file);
    }

    @Override
    public Instant startedAt() {
        return startedAt;
    }

    @Override
    public boolean running() {
        return running;
    }

    @Override
    public void stop() {
        time.executeAndWait(() -> finish(CaptureStopReason.STOPPED_BY_USER));
    }

    @Override
    public PacketStore packets() {
        return store;
    }

    @Override
    public CaptureStats stats() {
        long now = time.nowNanos();
        long[] totals = store.withStatistics(statistics -> new long[] {statistics.packets(), statistics.bytes(),
                statistics.firstNanos(), statistics.lastNanos()});
        Duration elapsed;
        double packetsPerSecond = 0;
        double bitsPerSecond = 0;
        synchronized (lock) {
            if (live) {
                long end = stoppedAt == null ? now : stoppedAt.getEpochSecond() * 1_000_000_000L + stoppedAt.getNano();
                elapsed = Duration.ofNanos(Math.max(0, end - startNanos));
                while (!recent.isEmpty() && recent.peekFirst()[0] < now - 1_000_000_000L) {
                    recent.removeFirst();
                }
                if (running) {
                    for (long[] slice : recent) {
                        packetsPerSecond += slice[1];
                        bitsPerSecond += slice[2] * 8.0;
                    }
                }
            } else {
                elapsed = totals[2] < 0 ? Duration.ZERO : Duration.ofNanos(totals[3] - totals[2]);
            }
        }
        return new CaptureStats(totals[0], totals[1], 0, 0, elapsed, packetsPerSecond, bitsPerSecond);
    }

    @Override
    public CaptureAnalysis analysis() {
        return analysis;
    }

    @Override
    public int saveAs(Path target, String displayFilter) throws CaptureException {
        DisplayFilter filter = SampleAnalysis.parse(displayFilter);
        if (closed) {
            throw new CaptureException(Kind.FAILED, "This capture has been closed.", "Open the capture again.");
        }
        int size = store.size();
        List<PcapFiles.Packet> packets = new ArrayList<>(size);
        for (int index = 0; index < size; index++) {
            SamplePacketStore.Packet packet = store.packet(index);
            if (filter.everything() || filter.matches(packet)) {
                packets.add(new PcapFiles.Packet(packet.timestamp, packet.bytes, packet.originalLength));
            }
        }
        try {
            PcapFiles.write(target, packets);
        } catch (IOException | RuntimeException e) {
            throw new CaptureException(Kind.FILE_NOT_WRITABLE, "The capture could not be saved to " + target + ".",
                    "Choose a folder you can write to, for example Documents.", e);
        }
        file = target;
        savedFile = target.toString();
        events.publish(new CaptureSaved(id, target, packets.size(), time.now()));
        return packets.size();
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        time.execute(() -> {
            finish(CaptureStopReason.STOPPED_BY_USER);
            store.close();
            onClosed.accept(this);
        });
    }
}
