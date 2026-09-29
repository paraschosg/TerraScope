package com.terrascope.model.capture;

/** An address and how much it sent plus received. */
public record Talker(String address, long packets, long bytes) {
}
