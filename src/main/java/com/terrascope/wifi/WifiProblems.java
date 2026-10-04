package com.terrascope.wifi;

import com.terrascope.service.WirelessException;
import com.terrascope.service.WirelessException.Kind;

/** The calm words for what can stop a survey, with what to do about it. Thread-safe. */
final class WifiProblems {

    static final String LOCATION_ADVICE = "Windows hides nearby networks from apps without location access. "
            + "Open Settings › Privacy & security › Location, turn on Location services and "
            + "\"Let desktop apps access your location\", then rescan.";

    private WifiProblems() {
    }

    static WirelessException noAdapter() {
        return new WirelessException(Kind.NO_ADAPTER, "This computer has no Wi-Fi adapter.",
                "Nearby networks needs a Wi-Fi adapter. If it has one, check that it is enabled in Settings › "
                        + "Network & internet.");
    }

    static WirelessException radioOff() {
        return new WirelessException(Kind.RADIO_OFF, "Wi-Fi is turned off.",
                "Turn Wi-Fi on (and flight mode off) in the quick settings, then rescan.");
    }

    static WirelessException serviceStopped() {
        return new WirelessException(Kind.SERVICE_STOPPED, "The Windows WLAN service is not running.",
                "Start the service \"WLAN AutoConfig\" (services.msc), or restart the computer.");
    }

    static WirelessException locationBlocked() {
        return new WirelessException(Kind.LOCATION_BLOCKED, "Windows withholds the list of nearby networks.",
                LOCATION_ADVICE);
    }

    /** The exception for a Win32 error code of the WLAN API. */
    static WirelessException of(int code, String doing) {
        return switch (code) {
            case WlanApi.ERROR_SERVICE_NOT_ACTIVE -> serviceStopped();
            case WlanApi.ERROR_ACCESS_DENIED -> locationBlocked();
            case WlanApi.ERROR_NOT_FOUND, WlanApi.ERROR_NOT_SUPPORTED -> noAdapter();
            case WlanApi.ERROR_NDIS_DOT11_POWER_STATE_INVALID -> radioOff();
            default -> new WirelessException(Kind.FAILED,
                    "Windows reported error " + code + " while " + doing + ".",
                    "Rescan in a moment. If it keeps happening, restart Wi-Fi.");
        };
    }
}
