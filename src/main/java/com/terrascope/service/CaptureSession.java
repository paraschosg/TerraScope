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

    String id();

    /** Adapter name for a live capture, file name for an opened file. */
    String sourceName();

    /** False for an opened file. */
    boolean live();

    /** Options of a live capture; empty for an opened file. */
    Optional<CaptureOptions> options();

    /** The file this session was opened from or last saved to. */
    Optional<Path> file();

    Instant startedAt();

    /** True while packets are still arriving (or a file is still being read). */
    boolean running();

    /** Stops capturing. Returns once the capture has stopped. Idempotent. */
    void stop();

    PacketStore packets();

    CaptureStats stats();

    CaptureAnalysis analysis();

    /**
     * Writes packets to a classic .pcap file.
     *
     * @param displayFilter blank = all packets, else only the matching ones
     * @return packets written
     */
    int saveAs(Path file, String displayFilter) throws CaptureException;

    /** Stops if running and releases the driver handle and working files. Idempotent. */
    @Override
    void close();
}
