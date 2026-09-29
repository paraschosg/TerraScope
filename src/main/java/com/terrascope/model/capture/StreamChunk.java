package com.terrascope.model.capture;

/**
 * Consecutive payload bytes sent in one direction of a stream.
 *
 * @param fromA          true when sent by endpoint A of the conversation
 * @param timestampNanos nanoseconds since the epoch, same base as {@link PacketSummary#timestampNanos()}
 */
public record StreamChunk(boolean fromA, long timestampNanos, byte[] data) {
}
