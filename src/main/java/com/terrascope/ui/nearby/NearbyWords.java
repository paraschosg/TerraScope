package com.terrascope.ui.nearby;

import com.terrascope.model.wifi.WifiAccessPoint;
import com.terrascope.model.wifi.WifiBand;
import com.terrascope.model.wifi.WifiNetwork;
import com.terrascope.model.wifi.WifiSecurity;
import com.terrascope.ui.kit.Chip;
import com.terrascope.ui.kit.Glyph;

import java.util.List;
import java.util.stream.Collectors;

/** The words and small decisions of the Nearby networks screen, as pure functions. Thread-safe. */
final class NearbyWords {

    static final String LISTENS_ONLY = "TerraScope only listens. It does not connect to or probe these networks.";
    static final String LOCATION_HINT = "If Windows hides nearby networks, allow location access in "
            + "Settings › Privacy & security › Location, then rescan.";

    private NearbyWords() {
    }

    /** "WPA2" chip variant and shape: disc for current protection, half disc for WPA, triangle for WEP, ring for open. */
    static Chip.Variant chipVariant(WifiSecurity security) {
        return switch (security) {
            case OPEN, WPA -> Chip.Variant.WARNING;
            case WEP -> Chip.Variant.DANGER;
            case UNKNOWN -> Chip.Variant.NEUTRAL;
            default -> Chip.Variant.SUCCESS;
        };
    }

    static Glyph chipMark(WifiSecurity security) {
        return switch (security) {
            case OPEN, UNKNOWN -> Glyph.RING;
            case WEP -> Glyph.TRIANGLE;
            case WPA -> Glyph.HALF_DISC;
            default -> Glyph.DISC;
        };
    }

    /** "-58 dBm". */
    static String dbm(int dbm) {
        return dbm + " dBm";
    }

    /** "2.4 + 5 GHz" for a network on two bands. */
    static String bands(WifiNetwork network) {
        List<WifiBand> bands = network.bands().stream().toList();
        if (bands.size() == 1) {
            return bands.getFirst().label();
        }
        return bands.stream().map(b -> b.label().replace(" GHz", "")).collect(Collectors.joining(" + ")) + " GHz";
    }

    /** "6", or "6, 36" for radios on several channels. */
    static String channels(WifiNetwork network) {
        return network.accessPoints().stream().map(WifiAccessPoint::channel).filter(c -> c > 0).distinct().sorted()
                .map(String::valueOf).collect(Collectors.joining(", "));
    }

    /** The vendor of the strongest radio that has one; empty when none. */
    static String vendor(WifiNetwork network) {
        return network.accessPoints().stream().map(WifiAccessPoint::vendor).filter(v -> !v.isEmpty()).findFirst()
                .orElse("");
    }

    /** "80 MHz" or "—" when not advertised. */
    static String width(WifiAccessPoint ap) {
        return ap.channelWidthMhz() > 0 ? ap.channelWidthMhz() + " MHz" : "—";
    }

    /** "7 devices, channel 12 % busy" from BSS Load, or empty. */
    static String load(WifiAccessPoint ap) {
        if (!ap.advertisesLoad()) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        if (ap.stations() >= 0) {
            text.append(ap.stations()).append(ap.stations() == 1 ? " device" : " devices");
        }
        if (ap.utilisationPercent() >= 0) {
            if (!text.isEmpty()) {
                text.append(", ");
            }
            text.append("channel ").append(ap.utilisationPercent()).append(" % busy");
        }
        return text.toString();
    }

    /** The words beside the signal bar: "Excellent", "Good", "Fair", "Weak". */
    static String signalWord(int dbm) {
        if (dbm >= -55) {
            return "Excellent";
        }
        if (dbm >= -67) {
            return "Good";
        }
        if (dbm >= -77) {
            return "Fair";
        }
        return "Weak";
    }

    /** "7 networks, 9 access points; 2 on 5 GHz" for the toolbar. */
    static String summary(int networks, int accessPoints) {
        return networks + (networks == 1 ? " network, " : " networks, ") + accessPoints
                + (accessPoints == 1 ? " access point" : " access points");
    }
}
