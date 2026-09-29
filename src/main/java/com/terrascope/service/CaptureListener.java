package com.terrascope.service;

import com.terrascope.model.capture.CaptureStats;
import com.terrascope.model.capture.CaptureStopReason;

/**
 * Live view of a capture session. Called on background threads, in order, never concurrently.
 * Implementations must return quickly and hop to the JavaFX thread themselves.
 */
public interface CaptureListener {

    /**
     * More packets are available in the session's store. Called at most about 20 times per second.
     *
     * @param packetCount the store's new size
     */
    default void onPackets(int packetCount) {
    }

    /** About once per second while the capture runs. */
    default void onStats(CaptureStats stats) {
    }

    /**
     * The capture ended; always the last call, exactly once. The session and its packets stay
     * usable until the session is closed.
     *
     * @param error what went wrong when the reason is ERROR or INTERFACE_LOST, else null
     */
    default void onStopped(CaptureStopReason reason, CaptureException error) {
    }
}
