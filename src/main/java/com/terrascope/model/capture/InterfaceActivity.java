package com.terrascope.model.capture;

/** Recent traffic on an adapter, for the interface picker. */
public record InterfaceActivity(String interfaceId, double packetsPerSecond, double bytesPerSecond) {
}
