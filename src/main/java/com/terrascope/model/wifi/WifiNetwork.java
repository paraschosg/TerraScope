package com.terrascope.model.wifi;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * A wireless network heard by this computer: one name (SSID) and the radios that announce it.
 * A network with a hidden name is listed once per radio.
 *
 * @param ssid         the network name; empty when hidden
 * @param hidden       true when the beacons leave the name out
 * @param security     the weakest protection any of its radios offers
 * @param accessPoints its radios, strongest first; never empty
 */
public record WifiNetwork(String ssid, boolean hidden, WifiSecurity security, List<WifiAccessPoint> accessPoints) {

    /** Strongest first, then by BSSID. */
    public static final Comparator<WifiAccessPoint> STRONGEST_FIRST =
            Comparator.comparingInt(WifiAccessPoint::signalDbm).reversed().thenComparing(WifiAccessPoint::bssid);

    public WifiNetwork {
        ssid = ssid == null ? "" : ssid;
        security = security == null ? WifiSecurity.UNKNOWN : security;
        Objects.requireNonNull(accessPoints, "accessPoints");
        if (accessPoints.isEmpty()) {
            throw new IllegalArgumentException("A network has at least one access point");
        }
        accessPoints = accessPoints.stream().sorted(STRONGEST_FIRST).toList();
    }

    /**
     * Identity across surveys: the name, or for a hidden network the BSSID of its first radio.
     * Two surveys of the same place give the same ids.
     */
    public String id() {
        return hidden ? "hidden:" + accessPoints.getFirst().bssid() : "ssid:" + ssid;
    }

    /** "Hidden network" for a hidden one, else the name. */
    public String displayName() {
        return hidden ? "Hidden network" : ssid;
    }

    /** The radio with the strongest signal. */
    public WifiAccessPoint strongest() {
        return accessPoints.getFirst();
    }

    /** True when this computer is connected to one of its radios. */
    public boolean connected() {
        return accessPoints.stream().anyMatch(WifiAccessPoint::connected);
    }

    /** The bands its radios use. */
    public Set<WifiBand> bands() {
        Set<WifiBand> bands = EnumSet.noneOf(WifiBand.class);
        accessPoints.forEach(ap -> bands.add(ap.band()));
        return bands;
    }

    /** True when a radio still offers TKIP. */
    public boolean offersTkip() {
        return accessPoints.stream().anyMatch(WifiAccessPoint::tkip);
    }

    /** The weakest of several protections, for a network whose radios differ. */
    public static WifiSecurity weakest(List<WifiSecurity> securities) {
        WifiSecurity weakest = null;
        for (WifiSecurity security : securities) {
            if (security == WifiSecurity.UNKNOWN) {
                continue;
            }
            if (weakest == null || security.ordinal() < weakest.ordinal()) {
                weakest = security;
            }
        }
        return weakest == null ? WifiSecurity.UNKNOWN : weakest;
    }
}
