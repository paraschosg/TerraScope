package com.terrascope.capture;

import com.terrascope.capture.store.RawPacket;
import com.terrascope.model.Availability;
import com.terrascope.model.capture.CaptureInterface;
import com.terrascope.model.capture.CaptureOptions;
import com.terrascope.model.capture.FilterProblem;
import com.terrascope.service.CaptureException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/** The native capture library as the capture service uses it. Thread-safe. */
public interface CaptureDriver {

    Availability availability();

    /** Adapters, the one carrying the default route first. */
    List<CaptureInterface> interfaces() throws CaptureException;

    /** Checks a BPF expression without capturing; blank is valid. */
    Optional<FilterProblem> checkFilter(String expression);

    /**
     * Opens an adapter with the options' capture filter applied.
     *
     * @throws CaptureException DRIVER_MISSING, NEEDS_ADMINISTRATOR, INTERFACE_NOT_FOUND,
     *                          INVALID_CAPTURE_FILTER or FAILED
     */
    LiveHandle open(CaptureOptions options) throws CaptureException;

    /**
     * Opens an adapter only to count its traffic: a short snapshot, not promiscuous, a small
     * buffer, no filter.
     */
    LiveHandle watch(String interfaceId) throws CaptureException;

    /**
     * Opens a capture file in a format only the library reads (pcapng).
     *
     * @param scratch a directory for a copy when the library cannot take the file's path
     */
    OfflineHandle openOffline(Path file, Path scratch) throws IOException;

    /** An open adapter. {@link #loop} runs on one thread; the other methods on another. */
    interface LiveHandle extends AutoCloseable {

        int linkType();

        /**
         * Delivers packets to {@code sink} on the calling thread until {@link #breakLoop()}.
         * Returns normally when broken off.
         *
         * @throws CaptureException FAILED when the adapter went away or the driver failed
         */
        void loop(Consumer<RawPacket> sink) throws CaptureException;

        /** Makes {@link #loop} return; call before {@link #close()}. */
        void breakLoop();

        /** Packets the driver dropped so far; call before {@link #close()}. */
        long dropped();

        @Override
        void close();
    }

    /** A capture file opened through the library. Not thread-safe. */
    interface OfflineHandle extends AutoCloseable {

        int linkType();

        /** The next packet, or null at the end of the file. */
        RawPacket next() throws IOException;

        @Override
        void close();
    }
}
