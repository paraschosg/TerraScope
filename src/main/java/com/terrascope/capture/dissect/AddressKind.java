package com.terrascope.capture.dissect;

/** What kind of address a packet row shows as its source and destination. */
public enum AddressKind {
    NONE,
    MAC,
    IPV4,
    IPV6;

    private static final AddressKind[] VALUES = values();

    public static AddressKind of(int ordinal) {
        return VALUES[ordinal];
    }
}
