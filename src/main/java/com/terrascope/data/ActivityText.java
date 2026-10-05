package com.terrascope.data;

import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.scan.ScanResult;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * The words of the activity log: a title that says what happened and a detail with the numbers.
 * Numbers carry units and group their thousands; sizes use decimal units (1 MB = 1,000,000 bytes).
 */
public final class ActivityText {

    /** A title or detail never gets longer than this; longer text ends in an ellipsis. */
    static final int LONGEST = 200;

    private static final int DEVICES_NAMED = 3;
    private static final String ELLIPSIS = "\u2026";

    private ActivityText() {
    }

    static String scanTitle(ScanResult result) {
        String targets = result.request().targets().isBlank() ? "no targets" : result.request().targets();
        return shortened(switch (result.state()) {
            case COMPLETED -> "Scanned " + targets;
            case CANCELLED -> "Stopped a scan of " + targets;
            case FAILED -> "A scan of " + targets + " failed";
            case RUNNING -> "Scanning " + targets;
        });
    }

    static String scanDetail(ScanResult result) {
        String found = counted(result.hostsUp(), "device") + " up, " + counted(result.openPorts(), "open port");
        if (result.findings().isEmpty()) {
            return found;
        }
        return found + ", " + counted(result.findings().size(), "finding");
    }

    static String newDevicesTitle(List<Device> devices) {
        return devices.size() == 1
                ? shortened("New device: " + devices.getFirst().displayName())
                : "Found " + counted(devices.size(), "new device");
    }

    static String newDevicesDetail(List<Device> devices) {
        if (devices.size() == 1) {
            Device device = devices.getFirst();
            return device.displayName().equals(device.address()) ? "" : device.address();
        }
        String named = devices.stream().limit(DEVICES_NAMED).map(Device::displayName)
                .collect(Collectors.joining(", "));
        int others = devices.size() - DEVICES_NAMED;
        return shortened(others > 0 ? named + " and " + counted(others, "other") : named);
    }

    static String captureTitle(CaptureSummary summary) {
        return shortened((summary.live() ? "Captured on " : "Opened the capture file ") + summary.sourceName());
    }

    static String captureDetail(CaptureSummary summary) {
        String volume = counted(summary.packets(), "packet") + ", " + size(summary.bytes());
        return summary.duration().isZero() ? volume : volume + ", " + lasting(summary.duration());
    }

    static String terminalDetail(int commandCount, Duration open) {
        String commands = counted(commandCount, "command");
        return open.isZero() ? commands : commands + " in " + lasting(open);
    }

    /** The first line of a command, shortened; the whole text is stored with the commands. */
    static String commandTitle(String commandLine) {
        String stripped = commandLine.strip();
        int lineEnd = stripped.indexOf('\n');
        return shortened(lineEnd < 0 ? stripped : stripped.substring(0, lineEnd).stripTrailing() + " " + ELLIPSIS);
    }

    /** "1 device", "14 devices", "12,345 packets". */
    public static String counted(long count, String singular) {
        return String.format(Locale.ROOT, "%,d %s", count, count == 1 ? singular : singular + "s");
    }

    static String size(long bytes) {
        if (bytes < 1_000) {
            return counted(bytes, "byte");
        }
        String[] units = {"kB", "MB", "GB", "TB"};
        double value = bytes;
        int unit = -1;
        do {
            value /= 1_000;
            unit++;
        } while (value >= 999.95 && unit < units.length - 1);
        return String.format(Locale.ROOT, "%.1f %s", value, units[unit]);
    }

    static String lasting(Duration duration) {
        long seconds = Math.max(0, duration.toSeconds());
        if (seconds < 60) {
            return seconds == 0 ? "under a second" : seconds + " s";
        }
        long minutes = seconds / 60;
        if (minutes < 60) {
            return minutes + " min";
        }
        return minutes % 60 == 0 ? minutes / 60 + " h" : minutes / 60 + " h " + minutes % 60 + " min";
    }

    /** At most {@link #LONGEST} characters, on one line. */
    public static String shortened(String text) {
        String line = text.strip().replaceAll("\\s+", " ");
        if (line.length() <= LONGEST) {
            return line;
        }
        int end = Character.isHighSurrogate(line.charAt(LONGEST - 2)) ? LONGEST - 2 : LONGEST - 1;
        return line.substring(0, end).stripTrailing() + ELLIPSIS;
    }

    /** "12 networks nearby" for a Wi-Fi survey. */
    static String wifiTitle(com.terrascope.model.wifi.WifiSurvey survey) {
        int count = survey.networks().size();
        return "Looked at nearby Wi-Fi: " + count + (count == 1 ? " network" : " networks");
    }

    /** "Reviewed example.test" for a web review. */
    static String webReviewTitle(java.util.List<String> origins, boolean spider) {
        String where = origins.isEmpty() ? "a site"
                : origins.getFirst() + (origins.size() > 1 ? " +" + (origins.size() - 1) : "");
        return (spider ? "Spidered " : "Reviewed ") + where;
    }

    /** "4 findings, 2 medium" for a web review. */
    static String webReviewDetail(int exchanges, int findings, int high, int medium) {
        if (findings == 0) {
            return counted(exchanges, "request") + ", no findings";
        }
        StringBuilder sb = new StringBuilder(counted(findings, "finding"));
        if (high > 0) {
            sb.append(", ").append(high).append(" high");
        }
        if (medium > 0) {
            sb.append(", ").append(medium).append(" medium");
        }
        return sb.toString();
    }

    /** "3 on 5 GHz, 1 open" for a Wi-Fi survey. */
    static String wifiDetail(com.terrascope.model.wifi.WifiSurvey survey) {
        long fiveOrSix = survey.networks().stream().filter(n -> n.bands().stream()
                .anyMatch(b -> b != com.terrascope.model.wifi.WifiBand.GHZ_2_4)).count();
        long weak = survey.networks().stream().filter(n -> n.security().weak()).count();
        String detail = fiveOrSix + " on 5 or 6 GHz";
        return weak == 0 ? detail : detail + ", " + weak + " with weak protection";
    }
}
