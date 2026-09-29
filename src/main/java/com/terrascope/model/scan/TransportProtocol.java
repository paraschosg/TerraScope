package com.terrascope.model.scan;

import java.util.Locale;

public enum TransportProtocol {
    TCP, UDP, SCTP;

    public static TransportProtocol parse(String text) {
        return switch (text.trim().toLowerCase(Locale.ROOT)) {
            case "tcp" -> TCP;
            case "udp" -> UDP;
            case "sctp" -> SCTP;
            default -> throw new IllegalArgumentException("Unknown protocol: " + text);
        };
    }

    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }
}
