package com.terrascope.model.wifi;

/**
 * How a wireless network protects who may join it and what is sent over it, as advertised in
 * its beacons. Ordered from weakest to strongest; {@link #UNKNOWN} last.
 */
public enum WifiSecurity {
    /** No password, no encryption. */
    OPEN("Open"),
    /** Wired Equivalent Privacy: broken since 2001. */
    WEP("WEP"),
    /** WPA (first version) or any network that still offers TKIP only. */
    WPA("WPA"),
    /** WPA2-Personal (pre-shared key, CCMP). */
    WPA2("WPA2"),
    /** WPA2 and WPA3 side by side ("transition mode"). */
    WPA2_WPA3("WPA2/WPA3"),
    /** WPA3-Personal (SAE) or Enhanced Open (OWE). */
    WPA3("WPA3"),
    /** WPA2- or WPA3-Enterprise: every user signs in with an own account (802.1X). */
    ENTERPRISE("Enterprise"),
    /** The beacons say too little to tell. */
    UNKNOWN("Unknown");

    private final String label;

    WifiSecurity(String label) {
        this.label = label;
    }

    /** The word shown in tables and chips, e.g. "WPA2/WPA3". */
    public String label() {
        return label;
    }

    /** True for protection that is missing or outdated: open, WEP and WPA/TKIP. */
    public boolean weak() {
        return this == OPEN || this == WEP || this == WPA;
    }

    /** True when the network uses a password or an account at all. */
    public boolean protectedNetwork() {
        return this != OPEN && this != UNKNOWN;
    }
}
