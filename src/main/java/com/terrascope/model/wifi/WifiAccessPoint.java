package com.terrascope.model.wifi;

import java.util.Locale;
import java.util.Objects;

/**
 * One radio of a wireless network as this computer hears it: what its beacons say and how strong
 * they arrive. Nothing here was asked of the access point; it all comes from beacons and probe
 * responses the adapter received.
 *
 * @param bssid          the radio's MAC address, lower case "aa:bb:cc:dd:ee:ff"
 * @param vendor         maker of the radio from the MAC prefix; empty when unknown
 * @param signalPercent  link quality as Windows reports it, 0..100
 * @param signalDbm      received signal strength in dBm, e.g. -58
 * @param band           frequency band
 * @param channel        primary channel number
 * @param frequencyMhz   centre frequency of the primary channel in MHz; 0 when unknown
 * @param channelWidthMhz 20, 40, 80, 160 or 320; 0 when not advertised
 * @param standard       e.g. "802.11ax"; empty when unknown
 * @param security       what this radio advertises
 * @param tkip           true when the radio still offers the outdated TKIP cipher
 * @param stations       devices connected to this radio as advertised in its BSS Load element;
 *                       -1 when not advertised
 * @param utilisationPercent how busy the channel is according to the radio, 0..100; -1 when not
 *                       advertised
 * @param connected      true when this computer is connected to this radio
 */
public record WifiAccessPoint(
        String bssid,
        String vendor,
        int signalPercent,
        int signalDbm,
        WifiBand band,
        int channel,
        int frequencyMhz,
        int channelWidthMhz,
        String standard,
        WifiSecurity security,
        boolean tkip,
        int stations,
        int utilisationPercent,
        boolean connected) {

    public WifiAccessPoint {
        bssid = Objects.requireNonNull(bssid, "bssid").toLowerCase(Locale.ROOT);
        vendor = vendor == null ? "" : vendor;
        Objects.requireNonNull(band, "band");
        standard = standard == null ? "" : standard;
        security = security == null ? WifiSecurity.UNKNOWN : security;
        signalPercent = Math.clamp(signalPercent, 0, 100);
        stations = Math.max(-1, stations);
        utilisationPercent = utilisationPercent < 0 ? -1 : Math.min(100, utilisationPercent);
    }

    /** dBm Windows would report for a link quality: 0 % is -100 dBm, 100 % is -50 dBm. */
    public static int dbmOfPercent(int percent) {
        return Math.clamp(percent, 0, 100) / 2 - 100;
    }

    /** The link quality Windows reports for a signal strength. */
    public static int percentOfDbm(int dbm) {
        return Math.clamp(2 * (dbm + 100), 0, 100);
    }

    /** True when the BSS Load element was in the beacon. */
    public boolean advertisesLoad() {
        return stations >= 0 || utilisationPercent >= 0;
    }

    /** The Wi-Fi generation of the standard: 4 for 802.11n ... 7 for 802.11be; 0 when older or unknown. */
    public int generation() {
        return switch (standard.toLowerCase(Locale.ROOT)) {
            case "802.11n" -> 4;
            case "802.11ac" -> 5;
            case "802.11ax" -> 6;
            case "802.11be" -> 7;
            default -> 0;
        };
    }

    /** "Wi-Fi 6 (802.11ax)", "802.11g", or empty. */
    public String standardLabel() {
        int generation = generation();
        if (generation == 0) {
            return standard;
        }
        return "Wi-Fi " + generation + " (" + standard + ")";
    }
}
