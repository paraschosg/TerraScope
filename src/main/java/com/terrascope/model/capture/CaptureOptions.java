package com.terrascope.model.capture;

import java.time.Duration;

/**
 * How to capture.
 *
 * @param interfaceId   {@link CaptureInterface#id()}
 * @param captureFilter BPF expression applied by the driver ("tcp port 443"); blank = everything
 * @param promiscuous   also see traffic not addressed to this computer
 * @param snapLength    bytes kept per packet
 * @param maxPackets    the capture stops by itself after this many packets
 * @param maxDuration   the capture stops by itself after this long; null = no limit
 */
public record CaptureOptions(
        String interfaceId,
        String captureFilter,
        boolean promiscuous,
        int snapLength,
        long maxPackets,
        Duration maxDuration) {

    public static final int DEFAULT_SNAP_LENGTH = 262_144;

    public CaptureOptions {
        captureFilter = captureFilter == null ? "" : captureFilter.trim();
        snapLength = Math.clamp(snapLength, 64, DEFAULT_SNAP_LENGTH);
        maxPackets = Math.clamp(maxPackets, 1L, 5_000_000L);
    }

    public static CaptureOptions defaults(String interfaceId, long maxPackets) {
        return new CaptureOptions(interfaceId, "", true, DEFAULT_SNAP_LENGTH, maxPackets, null);
    }

    public CaptureOptions withCaptureFilter(String filter) {
        return new CaptureOptions(interfaceId, filter, promiscuous, snapLength, maxPackets, maxDuration);
    }
}
