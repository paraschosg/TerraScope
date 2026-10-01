package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketLayer;
import com.terrascope.model.capture.PacketNote;

/** Transmission Control Protocol: header, options and the packet-list line in Wireshark's style. */
final class Tcp {

    private static final int MINIMUM_HEADER = 20;
    private static final int OPTION_END = 0;
    private static final int OPTION_NO_OPERATION = 1;
    private static final int OPTION_MAXIMUM_SEGMENT_SIZE = 2;
    private static final int OPTION_WINDOW_SCALE = 3;
    private static final int OPTION_SACK_PERMITTED = 4;
    private static final int OPTION_SACK = 5;
    private static final int OPTION_TIMESTAMPS = 8;
    private static final int MAX_WINDOW_SHIFT = 14;
    private static final String[] FLAG_NAMES = {"FIN", "SYN", "RST", "PSH", "ACK", "URG", "ECE", "CWR", "AE"};

    private Tcp() {
    }

    static void scan(Frame frame, int offset, int end) {
        Octets bytes = frame.bytes;
        int present = end - offset;
        if (present >= 4) {
            frame.sourcePort = bytes.u16(offset);
            frame.destinationPort = bytes.u16(offset + 2);
        }
        frame.tcpSequence = bytes.i32(offset + 4);
        frame.tcpAcknowledgement = bytes.i32(offset + 8);
        if (present >= 14) {
            frame.tcpFlags = bytes.u16(offset + 12) & 0x1ff;
            noteFlags(frame);
        }
        frame.tcpWindow = bytes.u16(offset + 14);
        if (present < MINIMUM_HEADER) {
            frame.layer(Protocol.TCP, offset, present, LayerState.CUT);
            return;
        }
        int headerLength = (bytes.u8(offset + 12) >>> 4) * 4;
        if (headerLength < MINIMUM_HEADER) {
            frame.layer(Protocol.TCP, offset, present, LayerState.INVALID);
            return;
        }
        if (headerLength > present) {
            frame.layer(Protocol.TCP, offset, present, LayerState.CUT);
            return;
        }
        if ((frame.tcpFlags & Frame.TCP_SYN) != 0) {
            frame.tcpWindowShift = windowShift(bytes, offset + MINIMUM_HEADER, offset + headerLength);
        }
        frame.layer(Protocol.TCP, offset, headerLength, LayerState.COMPLETE);
        frame.payloadOffset = offset + headerLength;
        frame.payloadCaptured = end - frame.payloadOffset;
        frame.payloadLength = frame.transportLength >= headerLength
                ? frame.transportLength - headerLength
                : frame.payloadCaptured;
    }

    private static void noteFlags(Frame frame) {
        if ((frame.tcpFlags & Frame.TCP_SYN) != 0) {
            frame.note(PacketNote.TCP_SYN);
        }
        if ((frame.tcpFlags & Frame.TCP_FIN) != 0) {
            frame.note(PacketNote.TCP_FIN);
        }
        if ((frame.tcpFlags & Frame.TCP_RST) != 0) {
            frame.note(PacketNote.TCP_RESET);
        }
    }

    /** The shift count of the window scale option, or -1 when the options carry none. */
    private static int windowShift(Octets bytes, int offset, int end) {
        int cursor = offset;
        while (cursor < end) {
            int kind = bytes.u8(cursor);
            if (kind == OPTION_END) {
                return -1;
            }
            if (kind == OPTION_NO_OPERATION) {
                cursor++;
                continue;
            }
            int length = bytes.u8(cursor + 1);
            if (length < 2 || length > end - cursor) {
                return -1;
            }
            if (kind == OPTION_WINDOW_SCALE && length == 3) {
                return Math.min(bytes.u8(cursor + 2), MAX_WINDOW_SHIFT);
            }
            cursor += length;
        }
        return -1;
    }

    static PacketLayer describe(Frame frame, int layer, StreamView stream) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        FieldList fields = new FieldList(bytes);
        int sourcePort = bytes.u16(offset);
        int destinationPort = bytes.u16(offset + 2);
        fields.number("Source port", WellKnown.port(sourcePort), offset, 2, FieldKey.TCP_SRCPORT, sourcePort);
        fields.number("Destination port", WellKnown.port(destinationPort), offset + 2, 2, FieldKey.TCP_DSTPORT,
                destinationPort);
        boolean whole = frame.layerState(layer) == LayerState.COMPLETE;
        if (stream.stream() >= 0) {
            fields.derived("Stream index", Integer.toString(stream.stream()), FieldKey.TCP_STREAM, stream.stream());
        }
        if (whole) {
            fields.derived("Segment length", Layers.bytes(frame.payloadLength), FieldKey.TCP_LEN,
                    frame.payloadLength);
        }
        int sequence = bytes.i32(offset + 4);
        int acknowledgement = bytes.i32(offset + 8);
        int flags = bytes.u16(offset + 12) & 0x1ff;
        fields.add("Sequence number", numbered(stream, stream.shownSequence(sequence), sequence), offset + 4, 4);
        if ((flags & Frame.TCP_ACK) != 0 || !bytes.has(offset + 12, 2)) {
            fields.add("Acknowledgment number",
                    numbered(stream, stream.shownAcknowledgement(acknowledgement), acknowledgement), offset + 8, 4);
        } else {
            fields.add("Acknowledgment number", (acknowledgement & 0xffff_ffffL) + " (not used, ACK is not set)",
                    offset + 8, 4);
        }
        int headerLength = (bytes.u8(offset + 12) >>> 4) * 4;
        fields.add("Header length", Layers.bytes(headerLength), offset + 12, 1);
        fields.group("Flags", String.format("0x%03x (%s)", flags, flagNames(flags)), offset + 12, 2,
                flagFields(bytes, offset, flags));
        int window = bytes.u16(offset + 14);
        fields.add("Window", Integer.toString(window), offset + 14, 2);
        if (bytes.has(offset + 14, 2) && stream.windowShift() > 0 && (flags & Frame.TCP_SYN) == 0) {
            fields.derived("Calculated window size", stream.shownWindow(window) + " (scaled by "
                    + (1 << stream.windowShift()) + ")");
        }
        fields.add("Checksum", Layers.hex16(bytes.u16(offset + 16)) + " (not verified)", offset + 16, 2);
        fields.add("Urgent pointer", Integer.toString(bytes.u16(offset + 18)), offset + 18, 2);
        if (headerLength > MINIMUM_HEADER) {
            int optionsEnd = offset + bytes.available(offset, headerLength);
            fields.group("Options", Layers.bytes(headerLength - MINIMUM_HEADER), offset + MINIMUM_HEADER,
                    headerLength - MINIMUM_HEADER, optionFields(bytes, offset + MINIMUM_HEADER, optionsEnd, stream));
        }
        if (headerLength < MINIMUM_HEADER && bytes.has(offset + 12, 1)) {
            fields.derived("Problem", "the header length of " + Layers.bytes(headerLength)
                    + " is below the minimum of 20");
        }
        for (TcpFinding finding : TcpFinding.values()) {
            if (stream.has(finding)) {
                fields.derived("Analysis", finding.label());
            }
        }
        return Layers.of(frame, layer, summary(frame, bytes, offset, stream), fields);
    }

    private static String numbered(StreamView stream, long shown, int raw) {
        return stream.relative() ? shown + " (relative, " + (raw & 0xffff_ffffL) + " as sent)" : Long.toString(shown);
    }

    private static String summary(Frame frame, Octets bytes, int offset, StreamView stream) {
        if (!bytes.has(offset, 4)) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        text.append("Src Port: ").append(bytes.u16(offset)).append(", Dst Port: ").append(bytes.u16(offset + 2));
        if (bytes.has(offset, 14)) {
            text.append(", Seq: ").append(stream.shownSequence(bytes.i32(offset + 4)));
            if ((bytes.u16(offset + 12) & Frame.TCP_ACK) != 0) {
                text.append(", Ack: ").append(stream.shownAcknowledgement(bytes.i32(offset + 8)));
            }
            text.append(", Len: ").append(frame.payloadLength);
        }
        return text.toString();
    }

    private static FieldList flagFields(Octets bytes, int offset, int flags) {
        FieldList fields = new FieldList(bytes);
        int low = offset + 13;
        fields.add("Congestion window reduced", bit(flags, 0x80), low, 1);
        fields.add("ECN echo", bit(flags, 0x40), low, 1);
        fields.add("Urgent", bit(flags, Frame.TCP_URG), low, 1);
        fields.number("Acknowledgment", bit(flags, Frame.TCP_ACK), low, 1, FieldKey.TCP_FLAGS_ACK,
                flags >>> 4 & 1);
        fields.number("Push", bit(flags, Frame.TCP_PSH), low, 1, FieldKey.TCP_FLAGS_PUSH, flags >>> 3 & 1);
        fields.number("Reset", bit(flags, Frame.TCP_RST), low, 1, FieldKey.TCP_FLAGS_RESET, flags >>> 2 & 1);
        fields.number("Syn", bit(flags, Frame.TCP_SYN), low, 1, FieldKey.TCP_FLAGS_SYN, flags >>> 1 & 1);
        fields.number("Fin", bit(flags, Frame.TCP_FIN), low, 1, FieldKey.TCP_FLAGS_FIN, flags & 1);
        return fields;
    }

    private static String bit(int flags, int mask) {
        return (flags & mask) != 0 ? "Set" : "Not set";
    }

    static String flagNames(int flags) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < FLAG_NAMES.length; i++) {
            if ((flags & 1 << i) != 0) {
                if (!text.isEmpty()) {
                    text.append(", ");
                }
                text.append(FLAG_NAMES[i]);
            }
        }
        return text.isEmpty() ? "None" : text.toString();
    }

    private static FieldList optionFields(Octets bytes, int offset, int end, StreamView stream) {
        FieldList fields = new FieldList(bytes);
        int cursor = offset;
        while (cursor < end) {
            int kind = bytes.u8(cursor);
            if (kind == OPTION_END) {
                fields.add("End of option list", Layers.bytes(end - cursor), cursor, end - cursor);
                break;
            }
            if (kind == OPTION_NO_OPERATION) {
                fields.add("No-operation", "", cursor, 1);
                cursor++;
                continue;
            }
            int length = bytes.u8(cursor + 1);
            if (length < 2 || length > end - cursor) {
                fields.add("Option " + kind, "invalid length " + length, cursor, end - cursor);
                break;
            }
            fields.add(optionName(kind), optionValue(bytes, kind, cursor, length, stream), cursor, length);
            cursor += length;
        }
        return fields;
    }

    private static String optionName(int kind) {
        return switch (kind) {
            case OPTION_MAXIMUM_SEGMENT_SIZE -> "Maximum segment size";
            case OPTION_WINDOW_SCALE -> "Window scale";
            case OPTION_SACK_PERMITTED -> "SACK permitted";
            case OPTION_SACK -> "SACK";
            case OPTION_TIMESTAMPS -> "Timestamps";
            case 30 -> "Multipath TCP";
            case 34 -> "TCP Fast Open";
            default -> "Option " + kind;
        };
    }

    private static String optionValue(Octets bytes, int kind, int offset, int length, StreamView stream) {
        if (kind == OPTION_MAXIMUM_SEGMENT_SIZE && length == 4) {
            return Layers.bytes(bytes.u16(offset + 2));
        }
        if (kind == OPTION_WINDOW_SCALE && length == 3) {
            int shift = Math.min(bytes.u8(offset + 2), MAX_WINDOW_SHIFT);
            return shift + " (multiply by " + (1 << shift) + ")";
        }
        if (kind == OPTION_SACK_PERMITTED) {
            return "";
        }
        if (kind == OPTION_TIMESTAMPS && length == 10) {
            return "TSval " + bytes.u32(offset + 2) + ", TSecr " + bytes.u32(offset + 6);
        }
        if (kind == OPTION_SACK && (length - 2) % 8 == 0) {
            StringBuilder text = new StringBuilder();
            for (int block = offset + 2; block < offset + length; block += 8) {
                if (!text.isEmpty()) {
                    text.append(", ");
                }
                text.append(stream.shownAcknowledgement(bytes.i32(block))).append('-')
                        .append(stream.shownAcknowledgement(bytes.i32(block + 4)));
            }
            return text.toString();
        }
        return Layers.bytes(length - 2);
    }

    static String info(Frame frame, int layer, StreamView stream) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        if (!bytes.has(offset, 4)) {
            return "TCP, incomplete header";
        }
        StringBuilder text = new StringBuilder(96);
        text.append(frame.sourcePort).append(" → ").append(frame.destinationPort);
        if (!bytes.has(offset, 14)) {
            return text.append(" [incomplete header]").toString();
        }
        int flags = frame.tcpFlags;
        text.append(" [").append(flagNames(flags)).append("] Seq=").append(stream.shownSequence(frame.tcpSequence));
        if ((flags & Frame.TCP_ACK) != 0) {
            text.append(" Ack=").append(stream.shownAcknowledgement(frame.tcpAcknowledgement));
        }
        if (bytes.has(offset + 14, 2)) {
            boolean handshake = (flags & Frame.TCP_SYN) != 0;
            text.append(" Win=").append(handshake ? frame.tcpWindow : stream.shownWindow(frame.tcpWindow));
        }
        if (frame.layerState(layer) != LayerState.COMPLETE) {
            return text.append(frame.layerState(layer) == LayerState.INVALID
                    ? " [bogus header length]" : " [incomplete header]").toString();
        }
        text.append(" Len=").append(frame.payloadLength);
        appendOptions(text, bytes, offset + MINIMUM_HEADER, offset + frame.layerLength(layer), stream);
        return text.toString();
    }

    private static void appendOptions(StringBuilder text, Octets bytes, int offset, int end, StreamView stream) {
        int cursor = offset;
        while (cursor < end) {
            int kind = bytes.u8(cursor);
            if (kind == OPTION_END) {
                return;
            }
            if (kind == OPTION_NO_OPERATION) {
                cursor++;
                continue;
            }
            int length = bytes.u8(cursor + 1);
            if (length < 2 || length > end - cursor) {
                return;
            }
            if (kind == OPTION_MAXIMUM_SEGMENT_SIZE && length == 4) {
                text.append(" MSS=").append(bytes.u16(cursor + 2));
            } else if (kind == OPTION_WINDOW_SCALE && length == 3) {
                text.append(" WS=").append(1 << Math.min(bytes.u8(cursor + 2), MAX_WINDOW_SHIFT));
            } else if (kind == OPTION_SACK_PERMITTED) {
                text.append(" SACK_PERM");
            } else if (kind == OPTION_TIMESTAMPS && length == 10) {
                text.append(" TSval=").append(bytes.u32(cursor + 2)).append(" TSecr=").append(bytes.u32(cursor + 6));
            } else if (kind == OPTION_SACK && length >= 10) {
                text.append(" SLE=").append(stream.shownAcknowledgement(bytes.i32(cursor + 2)))
                        .append(" SRE=").append(stream.shownAcknowledgement(bytes.i32(cursor + 6)));
            }
            cursor += length;
        }
    }
}
