package com.terrascope.model.capture;

/** Traffic between two addresses during one tick of a live capture. */
public record FlowSample(String source, String destination, ProtocolFamily family, int packets, long bytes) {
}
