package com.terrascope.model.capture;

/**
 * Traffic during one interval of the I/O graph.
 *
 * @param startNanos nanoseconds since the epoch, same base as {@link PacketSummary#timestampNanos()}
 * @param widthNanos length of the interval actually used
 */
public record IoBucket(long startNanos, long widthNanos, long packets, long bytes) {
}
