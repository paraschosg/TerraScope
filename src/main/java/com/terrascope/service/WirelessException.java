package com.terrascope.service;

/** A Wi-Fi survey could not be taken. The message says why, {@link #advice()} what to do. */
public class WirelessException extends TerraScopeException {

    public enum Kind {
        /** This computer has no Wi-Fi adapter, or Windows has no WLAN support installed. */
        NO_ADAPTER,
        /** The adapter's radio is switched off (Wi-Fi off, flight mode). */
        RADIO_OFF,
        /** The WLAN AutoConfig service is not running. */
        SERVICE_STOPPED,
        /** Windows withholds scan results: location access is off for desktop apps. */
        LOCATION_BLOCKED,
        FAILED
    }

    private final Kind kind;

    public WirelessException(Kind kind, String message, String advice) {
        this(kind, message, advice, null);
    }

    public WirelessException(Kind kind, String message, String advice, Throwable cause) {
        super(message, advice, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
