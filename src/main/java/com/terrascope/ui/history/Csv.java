package com.terrascope.ui.history;

import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.scan.ScanRecord;

import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

/**
 * The visible list of History as CSV (RFC 4180: comma separated, CRLF line ends, fields quoted
 * when they hold a comma, quote or line break). Times are ISO-8601 instants so that any program
 * can read them. Pure, thread-safe.
 */
public final class Csv {

    private Csv() {
    }

    public static String devices(List<Device> devices) {
        StringBuilder out = new StringBuilder();
        line(out, List.of("name", "type", "address", "mac", "vendor", "hostname", "label", "status", "open_ports",
                "first_seen", "last_seen", "times_seen", "gateway", "notes"));
        for (Device d : devices) {
            line(out, List.of(d.displayName(), d.type().known() ? d.type().label() : "", d.address(), text(d.mac()),
                    text(d.vendor()), text(d.hostname()),
                    text(d.label()), DeviceStatus.word(d),
                    d.openPorts().stream().map(String::valueOf).collect(Collectors.joining(" ")),
                    time(d.firstSeen()), time(d.lastSeen()), String.valueOf(d.timesSeen()), String.valueOf(d.gateway()),
                    d.notes()));
        }
        return out.toString();
    }

    public static String scans(List<ScanRecord> scans) {
        StringBuilder out = new StringBuilder();
        line(out, List.of("id", "started", "duration_seconds", "targets", "profile", "engine", "state", "devices_up",
                "open_ports", "findings"));
        for (ScanRecord s : scans) {
            line(out, List.of(String.valueOf(s.id()), time(s.startedAt()),
                    s.duration() == null ? "" : String.valueOf(s.duration().toSeconds()), s.targets(),
                    text(s.profileName()), s.engine() == null ? "" : s.engine().label(),
                    s.state() == null ? "" : s.state().name().toLowerCase(java.util.Locale.ROOT),
                    String.valueOf(s.hostsUp()), String.valueOf(s.openPorts()), String.valueOf(s.findings())));
        }
        return out.toString();
    }

    public static String captures(List<CaptureRecord> captures) {
        StringBuilder out = new StringBuilder();
        line(out, List.of("id", "started", "stopped", "source", "live", "capture_filter", "packets", "bytes",
                "dropped", "duration_seconds", "saved_file"));
        for (CaptureRecord record : captures) {
            CaptureSummary c = record.summary();
            line(out, List.of(String.valueOf(record.id()), time(c.startedAt()), time(c.stoppedAt()), text(c.sourceName()),
                    String.valueOf(c.live()), text(c.captureFilter()), String.valueOf(c.packets()),
                    String.valueOf(c.bytes()), String.valueOf(c.dropped()), String.valueOf(c.duration().toSeconds()),
                    text(c.savedFile())));
        }
        return out.toString();
    }

    /** One field, quoted when it must be. */
    public static String field(String value) {
        String text = value == null ? "" : value;
        if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")) {
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }

    private static void line(StringBuilder out, List<String> fields) {
        out.append(fields.stream().map(Csv::field).collect(Collectors.joining(","))).append("\r\n");
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private static String time(Instant at) {
        return at == null ? "" : at.toString();
    }
}
