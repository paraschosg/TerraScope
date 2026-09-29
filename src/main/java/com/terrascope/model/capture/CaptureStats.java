package com.terrascope.model.capture;

import java.time.Duration;

/**
 * Counters of a capture session.
 *
 * @param packets          packets stored
 * @param bytes            bytes on the wire of the stored packets
 * @param droppedByDriver  packets the capture driver could not deliver
 * @param droppedByApp     packets TerraScope could not keep up with
 * @param packetsPerSecond over the last second
 * @param bitsPerSecond    over the last second
 */
public record CaptureStats(
        long packets,
        long bytes,
        long droppedByDriver,
        long droppedByApp,
        Duration elapsed,
        double packetsPerSecond,
        double bitsPerSecond) {

    public static CaptureStats none() {
        return new CaptureStats(0, 0, 0, 0, Duration.ZERO, 0, 0);
    }

    public long dropped() {
        return droppedByDriver + droppedByApp;
    }
}
