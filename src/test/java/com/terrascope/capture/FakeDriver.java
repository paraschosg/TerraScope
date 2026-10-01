package com.terrascope.capture;

import com.terrascope.capture.dissect.Dissector;
import com.terrascope.capture.store.RawPacket;
import com.terrascope.model.Availability;
import com.terrascope.model.capture.CaptureInterface;
import com.terrascope.model.capture.CaptureOptions;
import com.terrascope.model.capture.FilterProblem;
import com.terrascope.service.CaptureException;
import com.terrascope.service.CaptureException.Kind;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

/**
 * A capture driver without hardware: an adapter "fake0" that delivers the given packets over and
 * over at a steady pace, optionally failing after a number of packets as a lost adapter would.
 */
final class FakeDriver implements CaptureDriver {

    static final String ADAPTER = "fake0";
    /** Packets delivered between two pauses; the Windows timer cannot pause for less than about a millisecond. */
    private static final int PACE_GROUP = 50;

    private final boolean available;
    private final List<byte[]> packets;
    private final long pauseNanos;
    private final int failAfter;
    final AtomicInteger open = new AtomicInteger();

    /**
     * @param pauseNanos average time between two packets
     * @param failAfter  packets after which the loop fails; -1 for never
     */
    FakeDriver(boolean available, List<byte[]> packets, long pauseNanos, int failAfter) {
        this.available = available;
        this.packets = packets;
        this.pauseNanos = pauseNanos;
        this.failAfter = failAfter;
    }

    @Override
    public Availability availability() {
        return available ? Availability.ready("Fake 1.0")
                : Availability.missing("Npcap is not installed", "No driver in this test.", "Install it.");
    }

    @Override
    public List<CaptureInterface> interfaces() throws CaptureException {
        requireAvailable();
        return List.of(new CaptureInterface(ADAPTER, "Fake", "Fake adapter", List.of("10.0.0.2"), null, false, true,
                true));
    }

    private void requireAvailable() throws CaptureException {
        if (!available) {
            throw new CaptureException(Kind.DRIVER_MISSING, "Npcap is not installed", "Install it.");
        }
    }

    @Override
    public Optional<FilterProblem> checkFilter(String expression) {
        return expression == null || expression.isBlank() || expression.startsWith("tcp")
                ? Optional.empty()
                : Optional.of(new FilterProblem("syntax error", -1));
    }

    @Override
    public LiveHandle open(CaptureOptions options) throws CaptureException {
        requireAvailable();
        if (!options.interfaceId().equals(ADAPTER)) {
            throw new CaptureException(Kind.INTERFACE_NOT_FOUND, "The adapter is not available", "Choose another.");
        }
        if (checkFilter(options.captureFilter()).isPresent()) {
            throw new CaptureException(Kind.INVALID_CAPTURE_FILTER, "The capture filter is not valid", "Fix it.");
        }
        return handle();
    }

    @Override
    public LiveHandle watch(String interfaceId) throws CaptureException {
        requireAvailable();
        return handle();
    }

    private LiveHandle handle() {
        open.incrementAndGet();
        return new LiveHandle() {
            private volatile boolean broken;
            private volatile boolean closed;

            @Override
            public int linkType() {
                return Dissector.LINK_ETHERNET;
            }

            @Override
            public void loop(Consumer<RawPacket> sink) throws CaptureException {
                int sent = 0;
                while (!broken) {
                    if (sent == failAfter) {
                        throw new CaptureException(Kind.FAILED, "Capturing stopped: the adapter went away", "Retry.");
                    }
                    byte[] bytes = packets.get(sent % packets.size());
                    sink.accept(new RawPacket(System.currentTimeMillis() * 1_000_000L, bytes.length, bytes.clone()));
                    sent++;
                    if (sent % PACE_GROUP == 0) {
                        LockSupport.parkNanos(pauseNanos * PACE_GROUP);
                    }
                }
            }

            @Override
            public void breakLoop() {
                broken = true;
            }

            @Override
            public long dropped() {
                return 0;
            }

            @Override
            public void close() {
                if (!closed) {
                    closed = true;
                    open.decrementAndGet();
                }
            }
        };
    }

    @Override
    public OfflineHandle openOffline(Path file, Path scratch) throws IOException {
        throw new IOException("pcapng files can only be opened when Npcap is installed");
    }
}
