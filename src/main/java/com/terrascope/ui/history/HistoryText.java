package com.terrascope.ui.history;

import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.model.scan.PortChange;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.Severity;
import com.terrascope.ui.kit.Chip;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.StateMark;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The words and numbers of the History screen. Pure, thread-safe. */
public final class HistoryText {

    /** A protocol family's share of a capture. */
    public record FamilyShare(ProtocolFamily family, long packets, double fraction) {
    }

    /** At most this many families in the protocol mix, plus Other (DESIGN §B5: 6 series plus Other). */
    public static final int MIX_SERIES = 6;

    private HistoryText() {
    }

    /** "16 scans, 5 findings". */
    public static String scanSummary(List<ScanRecord> scans) {
        long findings = scans.stream().mapToLong(ScanRecord::findings).sum();
        String text = Formats.plural(scans.size(), "scan", "scans");
        return findings > 0 ? text + ", " + Formats.plural(findings, "finding", "findings") : text;
    }

    /** "9 captures, 2 saved as files". */
    public static String captureSummary(List<CaptureRecord> captures) {
        long saved = captures.stream().filter(c -> c.summary().savedFile() != null).count();
        String text = Formats.plural(captures.size(), "capture", "captures");
        if (saved == 0) {
            return text;
        }
        return text + ", " + Formats.count(saved) + (saved == 1 ? " saved as a file" : " saved as files");
    }

    public static StateMark.Kind scanMark(ScanState state) {
        return switch (state) {
            case COMPLETED -> StateMark.Kind.ON;
            case CANCELLED -> StateMark.Kind.STOPPED;
            case FAILED -> StateMark.Kind.PROBLEM;
            case RUNNING -> StateMark.Kind.ACTIVE;
        };
    }

    public static String scanWord(ScanState state) {
        return switch (state) {
            case COMPLETED -> "Done";
            case CANCELLED -> "Cancelled";
            case FAILED -> "Failed";
            case RUNNING -> "Running";
        };
    }

    public static Chip.Variant severity(Severity severity) {
        return switch (severity) {
            case HIGH -> Chip.Variant.DANGER;
            case MEDIUM -> Chip.Variant.WARNING;
            case LOW -> Chip.Variant.NEUTRAL;
            case INFO -> Chip.Variant.INFO;
        };
    }

    /**
     * Packets per protocol family, largest first: at most {@value #MIX_SERIES} families, the rest
     * (and the OTHER family) folded into Other at the end. Fractions of all packets.
     */
    public static List<FamilyShare> mix(CaptureSummary summary) {
        Map<ProtocolFamily, Long> byFamily = new EnumMap<>(ProtocolFamily.class);
        long total = 0;
        for (Map.Entry<ProtocolKind, Long> entry : summary.packetsByProtocol().entrySet()) {
            byFamily.merge(entry.getKey().family(), entry.getValue(), Long::sum);
            total += entry.getValue();
        }
        if (total == 0) {
            return List.of();
        }
        long other = byFamily.getOrDefault(ProtocolFamily.OTHER, 0L);
        List<Map.Entry<ProtocolFamily, Long>> named = new ArrayList<>(byFamily.entrySet().stream()
                .filter(e -> e.getKey() != ProtocolFamily.OTHER && e.getValue() > 0)
                .sorted(Map.Entry.<ProtocolFamily, Long>comparingByValue(Comparator.reverseOrder())
                        .thenComparing(Map.Entry.comparingByKey()))
                .toList());
        List<FamilyShare> out = new ArrayList<>();
        for (int i = 0; i < named.size(); i++) {
            if (i < MIX_SERIES) {
                out.add(new FamilyShare(named.get(i).getKey(), named.get(i).getValue(),
                        named.get(i).getValue() / (double) total));
            } else {
                other += named.get(i).getValue();
            }
        }
        if (other > 0) {
            out.add(new FamilyShare(ProtocolFamily.OTHER, other, other / (double) total));
        }
        return List.copyOf(out);
    }

    /** "443/tcp open → filtered", "22/tcp newly open (ssh)". */
    public static String portChange(PortChange change) {
        String port = change.port() + "/" + change.protocol().label();
        String before = change.before() == null ? "not listed" : change.before().label();
        String after = change.after() == null ? "not listed" : change.after().label();
        if (change.before() == change.after()) {
            return port + " service " + nullToDash(change.serviceBefore()) + " \u2192 " + nullToDash(change.serviceAfter());
        }
        return port + " " + before + " \u2192 " + after;
    }

    /** Captures matching a search: source, filter, saved file and talker addresses. */
    public static boolean matches(CaptureRecord record, String query) {
        String wanted = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        if (wanted.isEmpty()) {
            return true;
        }
        CaptureSummary s = record.summary();
        if (contains(s.sourceName(), wanted) || contains(s.captureFilter(), wanted) || contains(s.savedFile(), wanted)) {
            return true;
        }
        return s.topTalkers().stream().anyMatch(t -> contains(t.address(), wanted));
    }

    /** The last part of a path: "C:\captures\home.pcapng" → "home.pcapng". */
    public static String fileName(String path) {
        if (path == null) {
            return null;
        }
        int cut = Math.max(path.lastIndexOf('\\'), path.lastIndexOf('/'));
        return cut < 0 ? path : path.substring(cut + 1);
    }

    private static boolean contains(String value, String wanted) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(wanted);
    }

    private static String nullToDash(String text) {
        return text == null || text.isBlank() ? "—" : text;
    }
}
