package com.terrascope.model.capture;

/** Coarse grouping of protocols; drives colours of traffic pulses and chart series. */
public enum ProtocolFamily {
    LINK("Link"),
    CONTROL("Control"),
    TCP("TCP"),
    UDP("UDP"),
    NAMES("Names"),
    WEB("Web"),
    SECURE("Secure"),
    OTHER("Other");

    private final String label;

    ProtocolFamily(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
