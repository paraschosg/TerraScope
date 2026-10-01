package com.terrascope.capture;

import com.terrascope.capture.store.RawPacket;
import com.terrascope.service.CaptureException;

import java.io.IOException;
import java.util.List;

/** Where the packets of a session come from: an adapter or a file. Used by the session's worker thread. */
interface PacketSource extends AutoCloseable {

    int linkType();

    /** Begins producing packets. */
    void start();

    /**
     * Adds up to {@code max} packets to {@code batch}, waiting at most {@code timeoutMillis} for the
     * first.
     *
     * @return packets added
     * @throws IOException when a file cannot be read on
     */
    int poll(List<RawPacket> batch, int max, long timeoutMillis) throws IOException, InterruptedException;

    /** True when no more packets will come. */
    boolean exhausted();

    /** Why the source ended by itself before being stopped, or null. */
    CaptureException failure();

    /** Stops producing and returns when the producer has stopped; packets already produced stay pollable. */
    void stop();

    /** Packets the capture driver dropped; known after {@link #stop()} and roughly while running. */
    long droppedByDriver();

    /** Packets that arrived faster than they could be stored. */
    long droppedBySource();

    @Override
    void close();
}
