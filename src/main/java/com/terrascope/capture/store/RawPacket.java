package com.terrascope.capture.store;

/**
 * A packet as the driver or a capture file delivers it, before it is stored.
 *
 * @param timestampNanos nanoseconds since the epoch
 * @param originalLength bytes the packet had on the wire
 * @param data           the captured bytes; the store copies them and does not keep the array
 */
public record RawPacket(long timestampNanos, int originalLength, byte[] data) {
}
