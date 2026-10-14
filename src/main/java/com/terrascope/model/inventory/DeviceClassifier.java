package com.terrascope.model.inventory;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Guesses a {@link DeviceType} from what a scan already recorded about a device: its MAC vendor,
 * its name, its open ports and the OS guess. Pure, order-aware (the most telling sign wins), and
 * conservative — it answers {@link DeviceType#UNKNOWN} rather than guess on one weak hint. No
 * request is made of the device; this only reads what is already known.
 */
public final class DeviceClassifier {

    private DeviceClassifier() {
    }

    public static DeviceType classify(Device device) {
        return classify(device.vendor(), device.hostname(), device.osFamily(), device.openPorts(), device.gateway());
    }

    public static DeviceType classify(String vendor, String hostname, String osFamily, List<Integer> openPorts,
                                      boolean gateway) {
        String name = lower(hostname);
        String maker = lower(vendor);
        String os = lower(osFamily);
        Set<Integer> ports = Set.copyOf(openPorts);

        // The gateway of this computer is a router, whatever else it looks like.
        if (gateway || nameHas(name, "router", "gateway", "speedport", "fritz", "openwrt", "deco", "orbi", "eero")) {
            return DeviceType.ROUTER;
        }
        // A clear name beats everything else.
        DeviceType byName = byName(name);
        if (byName.known()) {
            return byName;
        }
        // Then the vendor, for makers that build one kind of thing.
        DeviceType byVendor = byVendor(maker);
        if (byVendor.known()) {
            return byVendor;
        }
        // Then the ports a device opens.
        if (ports.contains(9100) || ports.contains(631) || ports.contains(515)) {
            return DeviceType.PRINTER;
        }
        if (ports.contains(554) || ports.contains(8554) || ports.contains(37777)) {
            return DeviceType.CAMERA;
        }
        if (ports.contains(445) && ports.contains(5000) || ports.contains(548) || ports.contains(111)) {
            return DeviceType.NAS;
        }
        if (ports.contains(32400) || ports.contains(8008) || ports.contains(8009) || ports.contains(7000)) {
            return DeviceType.TV;
        }
        // Then the operating system.
        if (os.contains("windows") || os.contains("macos") || os.contains("mac os")) {
            return DeviceType.COMPUTER;
        }
        if (os.contains("android") || os.contains("ios")) {
            return DeviceType.PHONE;
        }
        // A plain computer: the usual remote-access and file-sharing ports with nothing more telling.
        if (ports.contains(22) || ports.contains(3389) || ports.contains(139) || ports.contains(445)) {
            return DeviceType.COMPUTER;
        }
        return DeviceType.UNKNOWN;
    }

    private static DeviceType byName(String name) {
        if (nameHas(name, "printer", "jetdirect", "officejet", "laserjet", "deskjet", "envy", "ecotank")) {
            return DeviceType.PRINTER;
        }
        if (nameHas(name, "cam", "camera", "ipcam", "doorbell", "nvr", "reolink", "wyze")) {
            return DeviceType.CAMERA;
        }
        if (nameHas(name, "tv", "bravia", "appletv", "firetv", "chromecast", "roku", "shield")) {
            return DeviceType.TV;
        }
        if (nameHas(name, "homepod", "echo", "alexa", "sonos", "nest-audio", "nest-mini", "speaker")) {
            return DeviceType.SPEAKER;
        }
        if (nameHas(name, "nas", "synology", "diskstation", "qnap", "truenas", "freenas")) {
            return DeviceType.NAS;
        }
        if (nameHas(name, "playstation", "ps4", "ps5", "xbox", "nintendo", "switch")) {
            return DeviceType.GAME_CONSOLE;
        }
        if (nameHas(name, "iphone", "ipad", "android", "galaxy", "pixel", "oneplus")) {
            return DeviceType.PHONE;
        }
        if (nameHas(name, "macbook", "imac", "desktop", "laptop", "-pc", "thinkpad", "surface", "latitude")) {
            return DeviceType.COMPUTER;
        }
        if (nameHas(name, "server", "srv", "esxi", "proxmox")) {
            return DeviceType.SERVER;
        }
        if (nameHas(name, "bulb", "plug", "thermostat", "sensor", "shelly", "tasmota", "tuya",
                "smartthings", "hue", "lifx", "tado")) {
            return DeviceType.IOT;
        }
        return DeviceType.UNKNOWN;
    }

    private static DeviceType byVendor(String maker) {
        if (maker.isBlank()) {
            return DeviceType.UNKNOWN;
        }
        if (vendorHas(maker, "hikvision", "dahua", "axis communications", "reolink", "wyze", "amcrest")) {
            return DeviceType.CAMERA;
        }
        if (vendorHas(maker, "synology", "qnap")) {
            return DeviceType.NAS;
        }
        if (vendorHas(maker, "sonos")) {
            return DeviceType.SPEAKER;
        }
        if (vendorHas(maker, "roku", "vizio")) {
            return DeviceType.TV;
        }
        if (vendorHas(maker, "philips lighting", "signify", "espressif", "tuya", "shelly", "sonoff",
                "shenzhen coolkit")) {
            return DeviceType.IOT;
        }
        if (vendorHas(maker, "ubiquiti", "netgear", "zyxel", "aruba", "ruckus", "mikrotik")) {
            return DeviceType.ROUTER;
        }
        return DeviceType.UNKNOWN;
    }

    private static boolean nameHas(String name, String... needles) {
        return !name.isBlank() && anyContains(name, needles);
    }

    private static boolean vendorHas(String maker, String... needles) {
        return anyContains(maker, needles);
    }

    private static boolean anyContains(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
}
