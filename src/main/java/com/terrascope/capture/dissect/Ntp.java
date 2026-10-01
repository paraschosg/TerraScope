package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketLayer;

import java.time.Instant;

/** Network Time Protocol, versions 1 to 4. */
final class Ntp {

    static final int PORT = 123;
    private static final int HEADER = 48;
    /** Seconds between the NTP epoch (1900) and the Unix epoch (1970). */
    private static final long EPOCH_OFFSET = 2_208_988_800L;
    private static final int MODE_CONTROL = 6;

    private Ntp() {
    }

    static void scan(Frame frame, int offset, int end) {
        Octets bytes = frame.bytes;
        int mode = bytes.u8(offset) & 7;
        int minimum = mode >= MODE_CONTROL ? 4 : HEADER;
        LayerState state = LayerState.COMPLETE;
        if (end - offset < minimum) {
            state = frame.truncated() ? LayerState.CUT : LayerState.INVALID;
        }
        frame.layer(Protocol.NTP, offset, end - offset, state);
    }

    static PacketLayer describe(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        int end = offset + frame.layerLength(layer);
        FieldList fields = new FieldList(bytes);
        int first = bytes.u8(offset);
        int mode = first & 7;
        fields.add("Leap indicator", leapName(first >>> 6), offset, 1);
        fields.add("Version", Integer.toString(first >>> 3 & 7), offset, 1);
        fields.add("Mode", modeName(mode) + " (" + mode + ")", offset, 1);
        if (mode >= MODE_CONTROL) {
            fields.add("Message", Layers.bytes(end - offset - 1), offset + 1, end - offset - 1);
            return Layers.of(frame, layer, summary(bytes, offset), fields);
        }
        int stratum = bytes.u8(offset + 1);
        fields.add("Stratum", stratumName(stratum), offset + 1, 1);
        fields.add("Polling interval", "2^" + (byte) bytes.u8(offset + 2) + " s", offset + 2, 1);
        fields.add("Clock precision", "2^" + (byte) bytes.u8(offset + 3) + " s", offset + 3, 1);
        fields.add("Root delay", seconds(bytes.u32(offset + 4)), offset + 4, 4);
        fields.add("Root dispersion", seconds(bytes.u32(offset + 8)), offset + 8, 4);
        fields.add("Reference ID", referenceId(bytes, offset + 12, stratum), offset + 12, 4);
        fields.add("Reference timestamp", timestamp(bytes, offset + 16), offset + 16, 8);
        fields.add("Origin timestamp", timestamp(bytes, offset + 24), offset + 24, 8);
        fields.add("Receive timestamp", timestamp(bytes, offset + 32), offset + 32, 8);
        fields.add("Transmit timestamp", timestamp(bytes, offset + 40), offset + 40, 8);
        if (end - offset > HEADER) {
            fields.add("Extensions", Layers.bytes(end - offset - HEADER), offset + HEADER, end - offset - HEADER);
        }
        return Layers.of(frame, layer, summary(bytes, offset), fields);
    }

    private static String seconds(long fixedPoint) {
        return String.format("%.6f s", fixedPoint / 65536.0);
    }

    private static String referenceId(Octets bytes, int offset, int stratum) {
        if (stratum <= 1) {
            String code = bytes.ascii(offset, 4).replace(".", "").trim();
            return code.isEmpty() ? "0x" + bytes.hex(offset, 4) : code;
        }
        return Address.ipv4Text(bytes.u32(offset));
    }

    private static String timestamp(Octets bytes, int offset) {
        long seconds = bytes.u32(offset);
        long fraction = bytes.u32(offset + 4);
        if (seconds == 0 && fraction == 0) {
            return "not set";
        }
        long nanos = (fraction * 1_000_000_000L) >>> 32;
        return Instant.ofEpochSecond(seconds - EPOCH_OFFSET, nanos).toString();
    }

    private static String leapName(int indicator) {
        return switch (indicator) {
            case 0 -> "no warning";
            case 1 -> "last minute of the day has 61 seconds";
            case 2 -> "last minute of the day has 59 seconds";
            default -> "clock is not synchronised";
        };
    }

    private static String stratumName(int stratum) {
        if (stratum == 0) {
            return "0 (unspecified)";
        }
        if (stratum == 1) {
            return "1 (primary reference)";
        }
        return stratum <= 15 ? stratum + " (secondary reference)" : stratum + " (reserved)";
    }

    private static String modeName(int mode) {
        return switch (mode) {
            case 1 -> "symmetric active";
            case 2 -> "symmetric passive";
            case 3 -> "client";
            case 4 -> "server";
            case 5 -> "broadcast";
            case MODE_CONTROL -> "control message";
            case 7 -> "private";
            default -> "reserved";
        };
    }

    private static String summary(Octets bytes, int offset) {
        if (!bytes.has(offset, 1)) {
            return "";
        }
        int first = bytes.u8(offset);
        return "NTP Version " + (first >>> 3 & 7) + ", " + modeName(first & 7);
    }

    static String info(Frame frame, int layer) {
        String summary = summary(frame.bytes, frame.layerOffset(layer));
        return summary.isEmpty() ? "NTP, incomplete" : summary;
    }
}
