package com.terrascope.service;

import com.terrascope.model.Availability;
import com.terrascope.model.wifi.WifiAdapter;
import com.terrascope.model.wifi.WifiSurvey;

import java.util.List;
import java.util.OptionalInt;

/**
 * A passive survey of the Wi-Fi networks this computer can hear. The adapter listens for the
 * beacons networks send anyway; TerraScope never connects to these networks, never sends anything
 * to them and never probes their devices or ports.
 *
 * <p>Thread-safe. Every method may block and belongs off the JavaFX thread.
 */
public interface WirelessService {

    /**
     * Whether a survey can be taken now: a Wi-Fi adapter exists, its radio is on, the WLAN
     * service runs and Windows lets TerraScope see the results. Blocks for at most a second.
     */
    Availability availability();

    /** The Wi-Fi adapters of this computer; empty when there is none. */
    List<WifiAdapter> adapters() throws WirelessException;

    /**
     * Asks the adapter to refresh its list of networks, waits until it has (about four seconds at
     * most), reads the list and publishes {@code WifiSurveyed}. A refresh makes the adapter listen
     * on every channel; on some adapters it also sends the standard broadcast "who is there"
     * request every Wi-Fi device sends while it looks for networks. Nothing is addressed to any
     * particular network.
     *
     * @throws WirelessException when there is no adapter, the radio is off, the service is not
     *                           running or Windows withholds the results
     * @throws InterruptedException when the waiting thread is interrupted
     */
    WifiSurvey survey() throws WirelessException, InterruptedException;

    /**
     * The signal strength in dBm of the access point this computer is connected to, read without a
     * scan so it can be sampled often. Empty when not connected, when a survey is in progress, or
     * when it cannot be read. For the experimental signal-activity reading only.
     */
    default OptionalInt connectedSignalDbm() {
        return OptionalInt.empty();
    }

    /** A service for a context without a Wi-Fi engine: never available, never surveys. */
    static WirelessService absent() {
        return new WirelessService() {
            private static final Availability NONE = Availability.missing("Wi-Fi survey is not part of this setup",
                    "TerraScope was started without its Wi-Fi survey.", "Restart TerraScope.");

            @Override
            public Availability availability() {
                return NONE;
            }

            @Override
            public List<WifiAdapter> adapters() {
                return List.of();
            }

            @Override
            public WifiSurvey survey() throws WirelessException {
                throw new WirelessException(WirelessException.Kind.NO_ADAPTER, NONE.reason(), NONE.advice());
            }
        };
    }
}
