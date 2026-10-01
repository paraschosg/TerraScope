package com.terrascope.capture;

import com.terrascope.capture.analysis.Statistics;
import com.terrascope.capture.filter.DisplayFilter;
import com.terrascope.capture.filter.FilterSyntaxException;
import com.terrascope.capture.pcap.PcapWriter;
import com.terrascope.capture.store.Packets;
import com.terrascope.capture.store.RawPacket;
import com.terrascope.core.EventBus;
import com.terrascope.core.Events;
import com.terrascope.model.capture.CaptureOptions;
import com.terrascope.model.capture.CaptureStats;
import com.terrascope.model.capture.CaptureStopReason;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.model.capture.Talker;
import com.terrascope.service.CaptureAnalysis;
import com.terrascope.service.CaptureException;
import com.terrascope.service.CaptureException.Kind;
import com.terrascope.service.CaptureListener;
import com.terrascope.service.CaptureSession;
import com.terrascope.service.PacketStore;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * A live capture or an opened file. One worker thread moves packets from the source into the
 * store in batches and makes every listener call, so listener calls are ordered and never
 * concurrent; it starts calling only once the session has been handed to the caller.
 *
 * <p>Rates: {@code onPackets} at most every {@value #PACKETS_PAUSE_MILLIS} ms, {@code onStats} and the
 * statistics' rates every second, {@code TrafficTick} at most every {@value #TICK_MILLIS} ms and only
 * for live captures with traffic, plus one with the remainder when the capture stops.
 */
final class PacketSession implements CaptureSession {

    private static final Logger LOG = System.getLogger(PacketSession.class.getName());
    static final int BATCH = 1024;
    static final long PACKETS_PAUSE_MILLIS = 50;
    static final long TICK_MILLIS = 200;
    private static final long STATS_MILLIS = 1_000;
    private static final long POLL_MILLIS = 50;
    private static final int TOP = 10;

    private final String id;
    private final String sourceName;
    private final CaptureOptions options;
    private final Path openedFile;
    private final Instant startedAt;
    private final Packets packets;
    private final PacketSource source;
    private final CaptureListener listener;
    private final EventBus events;
    private final Clock clock;
    private final Consumer<PacketSession> onReleased;
    private final SessionAnalysis analysis;
    private final CountDownLatch handedOver = new CountDownLatch(1);
    private final CountDownLatch finished = new CountDownLatch(1);
    private final CountDownLatch released = new CountDownLatch(1);
    private final AtomicReference<CaptureStopReason> requested = new AtomicReference<>();
    private final AtomicBoolean closing = new AtomicBoolean();
    private final AtomicReference<Path> savedFile = new AtomicReference<>();
    private final long startNanos = System.nanoTime();
    private Thread worker;
    private volatile boolean running = true;
    private volatile Instant stoppedAt;
    private volatile CaptureStopReason stopReason;
    private volatile long elapsedNanos;
    private volatile double packetsPerSecond;
    private volatile double bitsPerSecond;

    /**
     * @param options    null for an opened file
     * @param openedFile null for a live capture
     * @param onReleased runs once the session is closed and its files are gone
     */
    PacketSession(String id, String sourceName, CaptureOptions options, Path openedFile, Packets packets,
            PacketSource source, CaptureListener listener, EventBus events, Clock clock,
                  Consumer<PacketSession> onReleased) {
        this.id = id;
        this.sourceName = sourceName;
        this.options = options;
        this.openedFile = openedFile;
        this.packets = packets;
        this.source = source;
        this.listener = listener == null ? new CaptureListener() { } : listener;
        this.events = events;
        this.clock = clock;
        this.onReleased = onReleased;
        this.startedAt = clock.instant();
        this.analysis = new SessionAnalysis(this, packets);
    }

    /** Announces the session, starts the source and the worker; listener calls wait for {@link #handOver()}. */
    void begin() {
        events.publish(new Events.CaptureStarted(id, sourceName, options, startedAt));
        source.start();
        worker = Thread.ofPlatform().name("terrascope-capture-worker-" + id.substring(0, 8)).daemon().start(this::work);
    }

    /** Lets the worker call the listener: the caller now holds the session. */
    void handOver() {
        handedOver.countDown();
    }

    // Worker -------------------------------------------------------------------------------------

    private void work() {
        List<RawPacket> batch = new ArrayList<>(BATCH);
        TrafficTicker ticker = live() ? new TrafficTicker() : null;
        CaptureStopReason reason = null;
        CaptureException error = null;
        int reported = -1;
        long lastPackets = 0;
        long lastStats = System.nanoTime();
        long lastTick = lastStats;
        long statsPackets = 0;
        long statsBytes = 0;
        boolean reading = false;
        try {
            handedOver.await();
            while (reason == null) {
                if (requested.get() != null) {
                    reason = requested.get();
                    break;
                }
                batch.clear();
                reading = true;
                source.poll(batch, BATCH, POLL_MILLIS);
                reading = false;
                int before = packets.size();
                if (!batch.isEmpty() && packets.append(batch) < batch.size()) {
                    reason = CaptureStopReason.LIMIT_REACHED;
                }
                if (ticker != null) {
                    ticker.add(packets, before, packets.size());
                }
                if (packets.full() || limitTimeReached()) {
                    reason = CaptureStopReason.LIMIT_REACHED;
                } else if (reason == null && source.exhausted()) {
                    error = source.failure();
                    reason = error != null ? CaptureStopReason.INTERFACE_LOST
                            : live() ? CaptureStopReason.ERROR : CaptureStopReason.END_OF_FILE;
                    if (error == null && live()) {
                        error = new CaptureException(Kind.FAILED, "The capture driver stopped delivering packets",
                                "Start a new capture.");
                    }
                }
                long now = System.nanoTime();
                elapsedNanos = now - startNanos;
                if (packets.size() != reported && now - lastPackets >= TimeUnit.MILLISECONDS.toNanos(PACKETS_PAUSE_MILLIS)) {
                    reported = packets.size();
                    lastPackets = now;
                    call(() -> listener.onPackets(packets.size()));
                }
                if (ticker != null && now - lastTick >= TimeUnit.MILLISECONDS.toNanos(TICK_MILLIS)) {
                    lastTick = now;
                    if (!ticker.isEmpty()) {
                        events.publish(new Events.TrafficTick(id, clock.instant(), ticker.drain(packets)));
                    }
                }
                if (now - lastStats >= TimeUnit.MILLISECONDS.toNanos(STATS_MILLIS)) {
                    double seconds = (now - lastStats) / 1e9;
                    packetsPerSecond = (packets.size() - statsPackets) / seconds;
                    bitsPerSecond = (packets.wireBytes() - statsBytes) * 8 / seconds;
                    statsPackets = packets.size();
                    statsBytes = packets.wireBytes();
                    lastStats = now;
                    CaptureStats stats = stats();
                    call(() -> listener.onStats(stats));
                }
            }
        } catch (InterruptedException e) {
            reason = CaptureStopReason.STOPPED_BY_USER;
        } catch (IOException e) {
            reason = CaptureStopReason.ERROR;
            error = reading
                    ? new CaptureException(Kind.FILE_NOT_READABLE, "Reading stopped: " + e.getMessage(),
                            "The packets read so far are shown. The rest of the file is damaged or cut off.", e)
                    : new CaptureException(Kind.FAILED, "The packets could not be stored: " + e.getMessage(),
                            "Free some disk space, then start again.", e);
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Capture session " + id + " failed", e);
            reason = packets.closed() ? CaptureStopReason.STOPPED_BY_USER : CaptureStopReason.ERROR;
            error = reason == CaptureStopReason.ERROR
                    ? new CaptureException(Kind.FAILED, "Capturing stopped: " + e.getMessage(), "Start a new capture.", e)
                    : null;
        } finally {
            finish(reason == null ? CaptureStopReason.STOPPED_BY_USER : reason, error, batch, ticker);
        }
    }

    private boolean limitTimeReached() {
        Duration limit = options == null ? null : options.maxDuration();
        return limit != null && System.nanoTime() - startNanos >= limit.toNanos();
    }

    /** Stops the source, stores what it still holds, and tells everybody. Worker thread. */
    private void finish(CaptureStopReason reason, CaptureException error, List<RawPacket> batch,
                        TrafficTicker ticker) {
        try {
            source.stop();
            if (reason != CaptureStopReason.LIMIT_REACHED && !packets.closed()) {
                batch.clear();
                while (source.poll(batch, BATCH, 0) > 0 && !packets.full()) {
                    int before = packets.size();
                    packets.append(batch);
                    if (ticker != null) {
                        ticker.add(packets, before, packets.size());
                    }
                    batch.clear();
                }
            }
            if (ticker != null && !ticker.isEmpty()) {
                events.publish(new Events.TrafficTick(id, clock.instant(), ticker.drain(packets)));
            }
        } catch (IOException | InterruptedException | RuntimeException e) {
            LOG.log(Level.DEBUG, "Packets left in the source of " + id + " were not stored", e);
        } finally {
            source.close();
        }
        elapsedNanos = System.nanoTime() - startNanos;
        stoppedAt = clock.instant();
        stopReason = reason;
        running = false;
        call(() -> listener.onPackets(packets.size()));
        CaptureStats stats = stats();
        call(() -> listener.onStats(stats));
        events.publish(new Events.CaptureStopped(id, summary()));
        call(() -> listener.onStopped(reason, error));
        finished.countDown();
    }

    private void call(Runnable listenerCall) {
        try {
            listenerCall.run();
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Capture listener failed", e);
        }
    }

    // CaptureSession -----------------------------------------------------------------------------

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
        return options != null;
    }

    @Override
    public Optional<CaptureOptions> options() {
        return Optional.ofNullable(options);
    }

    @Override
    public Optional<Path> file() {
        Path saved = savedFile.get();
        return Optional.ofNullable(saved != null ? saved : openedFile);
    }

    @Override
    public Instant startedAt() {
        return startedAt;
    }

    @Override
    public boolean running() {
        return running;
    }

    /** Stops with the given reason unless a stop is already under way. */
    void stop(CaptureStopReason reason) {
        requested.compareAndSet(null, reason);
        if (Thread.currentThread() == worker) {
            return;
        }
        handedOver.countDown();
        try {
            finished.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Stops capturing and returns once stopped. When called from a listener, which runs on the
     * session's own thread, it asks for the stop and returns at once.
     */
    @Override
    public void stop() {
        stop(CaptureStopReason.STOPPED_BY_USER);
    }

    @Override
    public PacketStore packets() {
        return packets;
    }

    Packets store() {
        return packets;
    }

    @Override
    public CaptureStats stats() {
        return new CaptureStats(packets.size(), packets.wireBytes(), source.droppedByDriver(),
                source.droppedBySource(), Duration.ofNanos(elapsedNanos), running ? packetsPerSecond : 0,
                running ? bitsPerSecond : 0);
    }

    @Override
    public CaptureAnalysis analysis() {
        return analysis;
    }

    /** What is remembered of the session, as of now. */
    CaptureSummary summary() {
        int size = packets.size();
        Map<ProtocolKind, Long> packetsByProtocol = new EnumMap<>(ProtocolKind.class);
        Map<ProtocolKind, Long> bytesByProtocol = new EnumMap<>(ProtocolKind.class);
        Statistics.byProtocol(packets).forEach((kind, counts) -> {
            packetsByProtocol.put(kind, counts[0]);
            bytesByProtocol.put(kind, counts[1]);
        });
        List<Talker> talkers = Statistics.endpoints(packets, DisplayFilter.ALL, TOP).stream()
                .map(endpoint -> new Talker(endpoint.address(), endpoint.packets(), endpoint.bytes()))
                .toList();
        List<ConversationStat> conversations = Statistics.conversations(packets, DisplayFilter.ALL, TOP);
        Instant first = size == 0 ? null : instant(packets.timestampNanos(0));
        Instant last = size == 0 ? null : instant(packets.timestampNanos(size - 1));
        Instant stopped = stoppedAt;
        Path saved = savedFile.get();
        return new CaptureSummary(id, sourceName, live(), options == null ? "" : options.captureFilter(), startedAt,
                stopped == null ? clock.instant() : stopped, first, last, size, packets.wireBytes(),
                source.droppedByDriver() + source.droppedBySource(), packetsByProtocol, bytesByProtocol, talkers,
                conversations, saved == null ? null : saved.toString(), stopReason);
    }

    private static Instant instant(long nanos) {
        return Instant.ofEpochSecond(Math.floorDiv(nanos, 1_000_000_000L), Math.floorMod(nanos, 1_000_000_000L));
    }

    @Override
    public int saveAs(Path file, String displayFilter) throws CaptureException {
        DisplayFilter filter;
        try {
            filter = DisplayFilter.compile(displayFilter);
        } catch (FilterSyntaxException e) {
            throw new CaptureException(Kind.INVALID_DISPLAY_FILTER, e.getMessage(), "Correct the display filter.");
        }
        Path target = file.toAbsolutePath().normalize();
        Path folder = target.getParent();
        Path part = null;
        int[] written = {0};
        try {
            if (folder == null || !Files.isDirectory(folder)) {
                throw new CaptureException(Kind.FILE_NOT_WRITABLE, "The folder " + folder + " does not exist",
                        "Choose an existing folder.");
            }
            if (Files.isDirectory(target)) {
                throw new CaptureException(Kind.FILE_NOT_WRITABLE, target + " is a folder", "Choose a file name.");
            }
            part = Files.createTempFile(folder, ".terrascope-", ".part");
            try (OutputStream out = Files.newOutputStream(part);
                 PcapWriter writer = new PcapWriter(out, packets.linkType())) {
                IOException[] failure = {null};
                Statistics.forEach(packets, filter, index -> {
                    if (failure[0] != null) {
                        return;
                    }
                    try {
                        writer.write(packets.timestampNanos(index), packets.originalLength(index),
                                packets.bytes(index));
                        written[0]++;
                    } catch (IOException e) {
                        failure[0] = e;
                    }
                });
                if (failure[0] != null) {
                    throw failure[0];
                }
            }
            try {
                Files.move(part, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
            }
            part = null;
        } catch (IOException e) {
            throw new CaptureException(Kind.FILE_NOT_WRITABLE, notWritable(target, e),
                    "Choose another folder or file name, or close the program that uses the file.", e);
        } catch (IllegalStateException e) {
            throw new CaptureException(Kind.FAILED, "The capture session was closed while saving", "", e);
        } finally {
            if (part != null) {
                try {
                    Files.deleteIfExists(part);
                } catch (IOException ignored) {
                    // A hidden leftover the user can delete; nothing else was written.
                }
            }
        }
        savedFile.set(target);
        events.publish(new Events.CaptureSaved(id, target, written[0], clock.instant()));
        return written[0];
    }

    private static String notWritable(Path target, IOException e) {
        if (e instanceof AccessDeniedException) {
            return "TerraScope may not write to " + target;
        }
        if (e instanceof FileSystemException system && system.getReason() != null) {
            return "The capture could not be saved to " + target + ": " + system.getReason();
        }
        return "The capture could not be saved to " + target + ": " + e.getMessage();
    }

    /** Returns at once; stopping and deleting the working file continue in the background. */
    @Override
    public void close() {
        if (!closing.compareAndSet(false, true)) {
            return;
        }
        Thread.ofVirtual().name("terrascope-capture-close-" + id.substring(0, 8)).start(this::release);
    }

    private void release() {
        try {
            requested.compareAndSet(null, CaptureStopReason.STOPPED_BY_USER);
            handedOver.countDown();
            finished.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            packets.close();
            released.countDown();
            onReleased.accept(this);
        }
    }

    /** Closes the session and waits until its working file is gone. */
    void closeAndWait(long timeoutMillis) {
        close();
        try {
            released.await(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
