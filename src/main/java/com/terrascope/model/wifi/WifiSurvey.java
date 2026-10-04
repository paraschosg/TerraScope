package com.terrascope.model.wifi;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * What one passive survey heard: the networks in range of this computer's Wi-Fi adapter at one
 * moment. Taken by listening only; nothing was sent to these networks.
 *
 * @param takenAt     when the adapter's list was read
 * @param adapterName the adapter that listened, e.g. "Wi-Fi"
 * @param networks    strongest first
 */
public record WifiSurvey(Instant takenAt, String adapterName, List<WifiNetwork> networks) {

    public WifiSurvey {
        Objects.requireNonNull(takenAt, "takenAt");
        adapterName = adapterName == null ? "" : adapterName;
        networks = networks.stream()
                .sorted((a, b) -> WifiNetwork.STRONGEST_FIRST.compare(a.strongest(), b.strongest()))
                .toList();
    }

    /** All radios of all networks. */
    public int accessPointCount() {
        return networks.stream().mapToInt(network -> network.accessPoints().size()).sum();
    }

    /** Radios on one band. */
    public long accessPointsOn(WifiBand band) {
        return networks.stream().flatMap(network -> network.accessPoints().stream())
                .filter(ap -> ap.band() == band).count();
    }

    /** The network this computer is connected to, if it heard it. */
    public java.util.Optional<WifiNetwork> connectedNetwork() {
        return networks.stream().filter(WifiNetwork::connected).findFirst();
    }
}
