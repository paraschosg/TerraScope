package com.terrascope.model.capture;

/** Traffic during one interval of the I/O graph. */
public record IoBucket(long startNanos, long packets, long bytes) {
}
