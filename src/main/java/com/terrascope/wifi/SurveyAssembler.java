package com.terrascope.wifi;

import com.terrascope.model.wifi.WifiAccessPoint;
import com.terrascope.model.wifi.WifiNetwork;
import com.terrascope.model.wifi.WifiSurvey;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Groups heard radios into networks: one network per name, one per radio for hidden names. A
 * radio heard twice (the BSS list can repeat entries) counts once, with its strongest signal.
 * Fills in the vendor from the MAC prefix and marks the radio this computer is connected to.
 * Stateless and thread-safe.
 */
final class SurveyAssembler {

    private SurveyAssembler() {
    }

    /**
     * @param connectedBssid the radio this computer is connected to; empty or null when none
     * @param connectedSsid  the network it is connected to, used when the BSSID is unknown
     * @param vendors        vendor of a MAC address
     */
    static WifiSurvey assemble(Instant takenAt, String adapterName, List<Heard> heard, String connectedBssid,
                               String connectedSsid, Function<String, Optional<String>> vendors) {
        String bssidConnected = connectedBssid == null ? "" : connectedBssid.toLowerCase(Locale.ROOT);
        String ssidConnected = connectedSsid == null ? "" : connectedSsid;
        Map<String, Heard> byBssid = new LinkedHashMap<>();
        for (Heard each : heard) {
            byBssid.merge(each.accessPoint().bssid(), each, (a, b) ->
                    a.accessPoint().signalDbm() >= b.accessPoint().signalDbm() ? a : b);
        }
        boolean bssidKnown = !bssidConnected.isEmpty() && byBssid.containsKey(bssidConnected);
        Map<String, List<WifiAccessPoint>> groups = new LinkedHashMap<>();
        Map<String, Heard> firstOfGroup = new LinkedHashMap<>();
        for (Heard each : byBssid.values()) {
            WifiAccessPoint ap = each.accessPoint();
            boolean connected = bssidKnown && ap.bssid().equals(bssidConnected);
            String vendor = ap.vendor().isEmpty() ? vendors.apply(ap.bssid()).orElse("") : ap.vendor();
            WifiAccessPoint filled = new WifiAccessPoint(ap.bssid(), vendor, ap.signalPercent(), ap.signalDbm(),
                    ap.band(), ap.channel(), ap.frequencyMhz(), ap.channelWidthMhz(), ap.standard(), ap.security(),
                    ap.tkip(), ap.stations(), ap.utilisationPercent(), connected);
            String key = each.hidden() ? "hidden:" + ap.bssid() : "ssid:" + each.ssid();
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(filled);
            firstOfGroup.putIfAbsent(key, each);
        }
        if (!bssidKnown && !ssidConnected.isEmpty()) {
            // Connected, but the radio is not in the list (or its BSSID unknown): mark the strongest of the name.
            List<WifiAccessPoint> ours = groups.get("ssid:" + ssidConnected);
            if (ours != null) {
                WifiAccessPoint best = ours.stream().max((a, b) -> Integer.compare(a.signalDbm(), b.signalDbm()))
                        .orElseThrow();
                ours.replaceAll(ap -> ap != best ? ap : new WifiAccessPoint(ap.bssid(), ap.vendor(),
                        ap.signalPercent(), ap.signalDbm(), ap.band(), ap.channel(), ap.frequencyMhz(),
                        ap.channelWidthMhz(), ap.standard(), ap.security(), ap.tkip(), ap.stations(),
                        ap.utilisationPercent(), true));
            }
        }
        List<WifiNetwork> networks = new ArrayList<>();
        for (var entry : groups.entrySet()) {
            Heard first = firstOfGroup.get(entry.getKey());
            List<WifiAccessPoint> aps = entry.getValue();
            networks.add(new WifiNetwork(first.hidden() ? "" : first.ssid(), first.hidden(),
                    WifiNetwork.weakest(aps.stream().map(WifiAccessPoint::security).toList()), aps));
        }
        return new WifiSurvey(takenAt, adapterName, networks);
    }
}
