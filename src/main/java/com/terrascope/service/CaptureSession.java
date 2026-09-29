package com.terrascope.service;

import com.terrascope.model.capture.CaptureOptions;
import com.terrascope.model.capture.CaptureStats;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

/**
 * A live capture or an opened capture file. Thread-safe. The packets stay available after the
 * capture stopped, until {@link #close()}.
 */
public interface CaptureSession extends AutoCloseable {

    /** Unique across runs of the app and across accounts: a random UUID. */
    String id();

    /** Adapter name for a live capture, file name for an opened file. */
    String sourceName();

    /** False for an opened file. */
    boolean live();

    /** Options of a live capture; empty for an opened file. */
    Optional<CaptureOptions> options();

    /** The file this session was opened from or last saved to. */
    Optional<Path> file();

    /**
     * Wall clock: when capturing began or the file was opened. Not the first packet's time;
     * relative times in the packet list count from {@code packets().summary(0).timestampNanos()}.
     */
    Instant startedAt();

    /** True while packets are still arriving (or a file is still being read). */
    boolean running();

    /** Stops capturing. Returns once the capture has stopped. Idempotent. Call off the JavaFX thread. */
    void stop();

    PacketStore packets();

    CaptureStats stats();

    CaptureAnalysis analysis();

    /**
     * Writes packets to a classic .pcap file. Also works while the capture runs: it writes the
     * packets present when the call starts. Publishes {@code CaptureSaved}. Call off the JavaFX thread.
     *
     * @param displayFilter blank = all packets, else only the matching ones
     * @return packets written
     */
    int saveAs(Path file, String displayFilter) throws CaptureException;

    /**
     * Releases the session. Returns at once and may be called on the JavaFX thread; stopping and
     * releasing the driver handle and working files continue in the background. Detach tables
     * first: the store and its views must not be read after close. Idempotent.
     */
    @Override
    void close();
}
