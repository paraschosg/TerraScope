package com.terrascope.model.capture;

/**
 * Consecutive payload bytes sent in one direction of a stream.
 *
 * @param fromA true when sent by endpoint A of the conversation
 */
public record StreamChunk(boolean fromA, long timestampNanos, byte[] data) {
}
