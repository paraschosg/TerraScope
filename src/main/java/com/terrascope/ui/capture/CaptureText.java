package com.terrascope.ui.capture;

import com.terrascope.model.capture.CaptureStats;
import com.terrascope.model.capture.CaptureStopReason;
import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.capture.FilterField;
import com.terrascope.model.capture.PacketDetail;
import com.terrascope.model.capture.PacketField;
import com.terrascope.model.capture.PacketLayer;
import com.terrascope.model.capture.PacketNote;
import com.terrascope.model.capture.PacketSummary;
import com.terrascope.ui.kit.Formats;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The words and small calculations of the capture screen, kept free of JavaFX so they can be
 * tested: status line, note labels, relative times, filter completion, byte-to-field lookup.
 * Pure functions, thread-safe.
 */
final class CaptureText {

    /** Most completions offered at once. */
    static final int COMPLETIONS = 8;

    private CaptureText() {
    }

    // Packet list --------------------------------------------------------------------------------

    /** Seconds since the first packet with six decimals: "1.204118". */
    static String relativeTime(long timestampNanos, long firstNanos) {
        return Formats.seconds(timestampNanos - firstNanos);
    }

    /**
     * The labels the screen adds before the Info text, in brackets: problem notes first, then the
     * others, each group in the order of {@link PacketNote}.
     */
    static List<String> noteLabels(Set<PacketNote> notes) {
        List<String> labels = new ArrayList<>();
        for (PacketNote note : PacketNote.values()) {
            if (note.problem() && notes.contains(note)) {
                labels.add("[" + note.label() + "]");
            }
        }
        for (PacketNote note : PacketNote.values()) {
            if (!note.problem() && notes.contains(note)) {
                labels.add("[" + note.label() + "]");
            }
        }
        return List.copyOf(labels);
    }

    /** Bracketed problem labels joined by spaces, e.g. "[Retransmission]"; empty for none. */
    static String problemLabels(Set<PacketNote> notes) {
        StringBuilder out = new StringBuilder();
        for (PacketNote note : PacketNote.values()) {
            if (note.problem() && notes.contains(note)) {
                if (!out.isEmpty()) {
                    out.append(' ');
                }
                out.append('[').append(note.label()).append(']');
            }
        }
        return out.toString();
    }

    /** Info preceded by the labels of the notes that are not problems: "[Connection opening] 51544 → 443 [SYN]". */
    static String infoWithPlainNotes(PacketSummary summary) {
        StringBuilder out = new StringBuilder();
        for (PacketNote note : PacketNote.values()) {
            if (!note.problem() && summary.notes().contains(note)) {
                out.append('[').append(note.label()).append("] ");
            }
        }
        return out.append(summary.info()).toString();
    }

    /** Everything a row says, for its accessible text and tooltip. */
    static String rowText(PacketSummary s, long firstNanos) {
        String labels = String.join(" ", noteLabels(s.notes()));
        return "Packet " + s.number() + ", " + relativeTime(s.timestampNanos(), firstNanos) + " s, "
                + s.source() + " to " + s.destination() + ", " + s.protocol().label() + ", "
                + s.originalLength() + " bytes" + (labels.isEmpty() ? "" : ", " + labels) + ", " + s.info();
    }

    /** True when the packet belongs to a TCP or UDP conversation one could follow. */
    static boolean followable(PacketSummary s) {
        return s.sourcePort() >= 0 && s.destinationPort() >= 0;
    }

    // Status line --------------------------------------------------------------------------------

    /** "12 482 shown"; "312 shown so far" while the filter is still catching up. */
    static String shown(int rows, boolean complete) {
        return Formats.count(rows) + " shown" + (complete ? "" : " so far");
    }

    /** The words after the mark of the status line. */
    static String status(String source, boolean live, boolean running, CaptureStopReason reason, long packets) {
        String count = Formats.plural(packets, "packet", "packets");
        if (live) {
            if (running) {
                return "Capturing on " + source + "  " + count;
            }
            String why = reason == null || reason == CaptureStopReason.STOPPED_BY_USER ? "Stopped" : reason.label();
            return why + " · " + source + "  " + count;
        }
        if (running) {
            return "Reading " + source + "  " + count;
        }
        return source + "  " + count;
    }

    /** " · 12 dropped" when the driver or the app lost packets, else empty. */
    static String dropped(CaptureStats stats) {
        return stats == null || stats.dropped() == 0 ? "" : Formats.count(stats.dropped()) + " dropped";
    }

    // Detail tree --------------------------------------------------------------------------------

    /** "Frame 1204: 66 bytes on wire, 66 captured". */
    static String frameTitle(PacketSummary s) {
        String wire = Formats.plural(s.originalLength(), "byte", "bytes") + " on wire";
        return "Frame " + s.number() + ": " + wire
                + (s.capturedLength() == s.originalLength() ? "" : ", " + Formats.count(s.capturedLength()) + " captured");
    }

    /** "Internet Protocol Version 4, Src: …". */
    static String layerTitle(PacketLayer layer) {
        return layer.summary() == null || layer.summary().isBlank() ? layer.name() : layer.name() + ", " + layer.summary();
    }

    /** "Source port: 443 (https)". */
    static String fieldText(PacketField field) {
        return field.value() == null || field.value().isEmpty() ? field.name() : field.name() + ": " + field.value();
    }

    /**
     * What sits narrowest around a byte: the shortest field covering {@code offset}, else the
     * shortest layer covering it, else null.
     */
    static Object narrowestAt(PacketDetail detail, int offset) {
        Object best = null;
        int bestLength = Integer.MAX_VALUE;
        for (PacketLayer layer : detail.layers()) {
            for (PacketField field : layer.fields()) {
                PacketField found = narrowestField(field, offset);
                if (found != null && found.length() < bestLength) {
                    best = found;
                    bestLength = found.length();
                }
            }
        }
        if (best != null) {
            return best;
        }
        for (PacketLayer layer : detail.layers()) {
            if (covers(layer.offset(), layer.length(), offset) && layer.length() < bestLength) {
                best = layer;
                bestLength = layer.length();
            }
        }
        return best;
    }

    private static PacketField narrowestField(PacketField field, int offset) {
        PacketField best = covers(field.offset(), field.length(), offset) ? field : null;
        for (PacketField child : field.children()) {
            PacketField inner = narrowestField(child, offset);
            if (inner != null && (best == null || inner.length() <= best.length())) {
                best = inner;
            }
        }
        return best;
    }

    static boolean covers(int start, int length, int offset) {
        return start >= 0 && length > 0 && offset >= start && offset < start + length;
    }

    // Hex dump -----------------------------------------------------------------------------------

    /** Offset of a hex line: four lower-case hex digits, more when needed: "0010", "1a2b0". */
    static String hexOffset(int offset) {
        return String.format(Locale.ROOT, "%04x", offset);
    }

    /** Two lower-case hex digits. */
    static String hexByte(byte value) {
        return String.format(Locale.ROOT, "%02x", value & 0xff);
    }

    /** The ASCII column: printable characters as themselves, everything else as '.'. */
    static char printable(byte value) {
        int c = value & 0xff;
        return c >= 0x20 && c < 0x7f ? (char) c : '.';
    }

    /** Lines needed for {@code length} bytes. */
    static int hexLines(int length, int perLine) {
        return (length + perLine - 1) / perLine;
    }

    // Statistics ---------------------------------------------------------------------------------

    /** "192.168.1.42:51544 ⇄ 142.250.7.3:443"; addresses alone when the protocol has no ports. */
    static String conversation(ConversationStat c) {
        return endpoint(c.addressA(), c.portA()) + " ⇄ " + endpoint(c.addressB(), c.portB());
    }

    static String endpoint(String address, int port) {
        return port < 0 ? address : Formats.endpoint(address, port);
    }

    /** "TLS · 23 packets (12 from A, 11 from B) · 18.4 kB". */
    static String conversationDetail(ConversationStat c) {
        return c.protocol().label() + " · " + Formats.plural(c.packets(), "packet", "packets")
                + " (" + Formats.count(c.packetsAToB()) + " from A, " + Formats.count(c.packetsBToA()) + " from B) · "
                + Formats.bytes(c.bytes());
    }

    // Display filter completion ------------------------------------------------------------------

    /** The field name being typed just before {@code caret}: letters, digits, '_' and '.'. */
    static String completionToken(String text, int caret) {
        int end = Math.clamp(caret, 0, text.length());
        int start = end;
        while (start > 0 && isNameChar(text.charAt(start - 1))) {
            start--;
        }
        if (start < end && Character.isDigit(text.charAt(start))) {
            return "";
        }
        return text.substring(start, end);
    }

    /**
     * Fields to offer for {@code token}: names starting with it first, then names containing it,
     * alphabetically within each group; nothing for a blank token or an exact match alone.
     */
    static List<FilterField> complete(List<FilterField> fields, String token) {
        if (token == null || token.isBlank()) {
            return List.of();
        }
        String wanted = token.toLowerCase(Locale.ROOT);
        List<FilterField> starts = new ArrayList<>();
        List<FilterField> contains = new ArrayList<>();
        for (FilterField field : fields) {
            String name = field.name().toLowerCase(Locale.ROOT);
            if (name.startsWith(wanted)) {
                starts.add(field);
            } else if (name.contains(wanted)) {
                contains.add(field);
            }
        }
        Comparator<FilterField> byName = Comparator.comparing(FilterField::name);
        starts.sort(byName);
        contains.sort(byName);
        List<FilterField> all = new ArrayList<>(starts);
        all.addAll(contains);
        if (all.size() == 1 && all.getFirst().name().equalsIgnoreCase(token)) {
            return List.of();
        }
        return List.copyOf(all.subList(0, Math.min(COMPLETIONS, all.size())));
    }

    /** {@code text} with the token before {@code caret} replaced by {@code name}. */
    static String insertCompletion(String text, int caret, String name) {
        int end = Math.clamp(caret, 0, text.length());
        String token = completionToken(text, end);
        return text.substring(0, end - token.length()) + name + text.substring(end);
    }

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '.';
    }
}
