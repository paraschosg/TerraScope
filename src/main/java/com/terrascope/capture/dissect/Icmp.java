package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketLayer;
import com.terrascope.model.capture.PacketNote;

/** Internet Control Message Protocol for IPv4. The layer covers the whole message. */
final class Icmp {

    private static final int HEADER = 8;
    private static final int ECHO_REPLY = 0;
    private static final int UNREACHABLE = 3;
    private static final int REDIRECT = 5;
    private static final int ECHO_REQUEST = 8;
    private static final int TIME_EXCEEDED = 11;
    private static final int PARAMETER_PROBLEM = 12;

    private Icmp() {
    }

    static void scan(Frame frame, int offset, int end) {
        Octets bytes = frame.bytes;
        int present = end - offset;
        if (present >= 2 && frame.fields != null) {
            frame.fields.number(FieldKey.ICMP_TYPE, bytes.u8(offset));
            frame.fields.number(FieldKey.ICMP_CODE, bytes.u8(offset + 1));
        }
        if (bytes.u8(offset) == UNREACHABLE) {
            frame.note(PacketNote.ICMP_UNREACHABLE);
        }
        frame.layer(Protocol.ICMP, offset, present, present < HEADER ? LayerState.CUT : LayerState.COMPLETE);
    }

    static PacketLayer describe(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        int end = offset + frame.layerLength(layer);
        FieldList fields = new FieldList(bytes);
        int type = bytes.u8(offset);
        int code = bytes.u8(offset + 1);
        fields.number("Type", type + " (" + typeName(type) + ")", offset, 1, FieldKey.ICMP_TYPE, type);
        String codeName = codeName(type, code);
        fields.number("Code", codeName.isEmpty() ? Integer.toString(code) : code + " (" + codeName + ")",
                offset + 1, 1, FieldKey.ICMP_CODE, code);
        fields.add("Checksum", Layers.hex16(bytes.u16(offset + 2)) + " (not verified)", offset + 2, 2);
        int body = offset + HEADER;
        switch (type) {
            case ECHO_REQUEST, ECHO_REPLY -> {
                fields.add("Identifier", Layers.hex16(bytes.u16(offset + 4)), offset + 4, 2);
                fields.add("Sequence number", Integer.toString(bytes.u16(offset + 6)), offset + 6, 2);
                fields.add("Data", Layers.bytes(end - body), body, end - body);
            }
            case UNREACHABLE -> {
                if (code == 4) {
                    fields.add("Next-hop MTU", Integer.toString(bytes.u16(offset + 6)), offset + 6, 2);
                }
                QuotedDatagram.describeIpv4(fields, body, end);
            }
            case REDIRECT -> {
                fields.add("Gateway address", Address.ipv4Text(bytes.u32(offset + 4)), offset + 4, 4);
                QuotedDatagram.describeIpv4(fields, body, end);
            }
            case TIME_EXCEEDED, PARAMETER_PROBLEM, 4 -> QuotedDatagram.describeIpv4(fields, body, end);
            default -> {
                fields.add("Rest of header", "0x" + bytes.hex(offset + 4, 4), offset + 4, 4);
                fields.add("Data", Layers.bytes(end - body), body, end - body);
            }
        }
        return Layers.of(frame, layer, bytes.has(offset, 2) ? summary(type, code) : "", fields);
    }

    private static String summary(int type, int code) {
        String codeName = codeName(type, code);
        return codeName.isEmpty() ? typeName(type) : typeName(type) + " (" + codeName + ")";
    }

    static String info(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        if (!bytes.has(offset, 2)) {
            return "ICMP, incomplete";
        }
        int type = bytes.u8(offset);
        String text = summary(type, bytes.u8(offset + 1));
        if ((type == ECHO_REQUEST || type == ECHO_REPLY) && bytes.has(offset, HEADER)) {
            text += " id=" + Layers.hex16(bytes.u16(offset + 4)) + ", seq=" + bytes.u16(offset + 6);
            if (frame.hopLimit >= 0) {
                text += ", ttl=" + frame.hopLimit;
            }
        }
        return text;
    }

    private static String typeName(int type) {
        return switch (type) {
            case ECHO_REPLY -> "Echo (ping) reply";
            case UNREACHABLE -> "Destination unreachable";
            case 4 -> "Source quench";
            case REDIRECT -> "Redirect";
            case ECHO_REQUEST -> "Echo (ping) request";
            case 9 -> "Router advertisement";
            case 10 -> "Router solicitation";
            case TIME_EXCEEDED -> "Time-to-live exceeded";
            case PARAMETER_PROBLEM -> "Parameter problem";
            case 13 -> "Timestamp request";
            case 14 -> "Timestamp reply";
            case 17 -> "Address mask request";
            case 18 -> "Address mask reply";
            default -> "Type " + type;
        };
    }

    private static String codeName(int type, int code) {
        if (type == UNREACHABLE) {
            return switch (code) {
                case 0 -> "Network unreachable";
                case 1 -> "Host unreachable";
                case 2 -> "Protocol unreachable";
                case 3 -> "Port unreachable";
                case 4 -> "Fragmentation needed";
                case 5 -> "Source route failed";
                case 6 -> "Network unknown";
                case 7 -> "Host unknown";
                case 9 -> "Network administratively prohibited";
                case 10 -> "Host administratively prohibited";
                case 13 -> "Communication administratively filtered";
                default -> "";
            };
        }
        if (type == TIME_EXCEEDED) {
            return code == 0 ? "Time to live exceeded in transit" : code == 1 ? "Fragment reassembly time exceeded" : "";
        }
        if (type == REDIRECT) {
            return switch (code) {
                case 0 -> "Redirect for network";
                case 1 -> "Redirect for host";
                default -> "";
            };
        }
        return "";
    }
}
