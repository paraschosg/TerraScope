package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketLayer;
import com.terrascope.model.capture.PacketNote;

/**
 * ICMP for IPv6, including neighbour discovery and multicast listener messages. The layer covers
 * the whole message.
 */
final class Icmpv6 {

    private static final int HEADER = 8;
    private static final int UNREACHABLE = 1;
    private static final int PACKET_TOO_BIG = 2;
    private static final int TIME_EXCEEDED = 3;
    private static final int PARAMETER_PROBLEM = 4;
    private static final int ECHO_REQUEST = 128;
    private static final int ECHO_REPLY = 129;
    private static final int ROUTER_SOLICITATION = 133;
    private static final int ROUTER_ADVERTISEMENT = 134;
    private static final int NEIGHBOR_SOLICITATION = 135;
    private static final int NEIGHBOR_ADVERTISEMENT = 136;
    private static final int REDIRECT = 137;
    private static final int OPTION_SOURCE_LINK_ADDRESS = 1;
    private static final int OPTION_TARGET_LINK_ADDRESS = 2;
    private static final int MAX_OPTIONS = 32;

    private Icmpv6() {
    }

    static void scan(Frame frame, int offset, int end) {
        Octets bytes = frame.bytes;
        int present = end - offset;
        int type = bytes.u8(offset);
        if (present >= 2 && frame.fields != null) {
            frame.fields.number(FieldKey.ICMPV6_TYPE, type);
            frame.fields.number(FieldKey.ICMPV6_CODE, bytes.u8(offset + 1));
        }
        if (type == UNREACHABLE) {
            frame.note(PacketNote.ICMP_UNREACHABLE);
        }
        frame.layer(Protocol.ICMPV6, offset, present,
                present < bodyOffset(type) ? LayerState.CUT : LayerState.COMPLETE);
    }

    /**
     * Bytes a message of this type has at least; behind them the options of a neighbour discovery
     * message, or the data of any other, begin.
     */
    private static int bodyOffset(int type) {
        return switch (type) {
            case ROUTER_ADVERTISEMENT -> 16;
            case NEIGHBOR_SOLICITATION, NEIGHBOR_ADVERTISEMENT -> 24;
            case REDIRECT -> 40;
            default -> HEADER;
        };
    }

    static PacketLayer describe(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        int end = offset + frame.layerLength(layer);
        FieldList fields = new FieldList(bytes);
        int type = bytes.u8(offset);
        int code = bytes.u8(offset + 1);
        fields.number("Type", type + " (" + typeName(type) + ")", offset, 1, FieldKey.ICMPV6_TYPE, type);
        String codeName = codeName(type, code);
        fields.number("Code", codeName.isEmpty() ? Integer.toString(code) : code + " (" + codeName + ")",
                offset + 1, 1, FieldKey.ICMPV6_CODE, code);
        fields.add("Checksum", Layers.hex16(bytes.u16(offset + 2)) + " (not verified)", offset + 2, 2);
        int body = offset + bodyOffset(type);
        switch (type) {
            case ECHO_REQUEST, ECHO_REPLY -> {
                fields.add("Identifier", Layers.hex16(bytes.u16(offset + 4)), offset + 4, 2);
                fields.add("Sequence number", Integer.toString(bytes.u16(offset + 6)), offset + 6, 2);
                fields.add("Data", Layers.bytes(end - body), body, end - body);
            }
            case PACKET_TOO_BIG -> {
                fields.add("MTU", Long.toString(bytes.u32(offset + 4)), offset + 4, 4);
                QuotedDatagram.describeIpv6(fields, body, end);
            }
            case UNREACHABLE, TIME_EXCEEDED, PARAMETER_PROBLEM -> QuotedDatagram.describeIpv6(fields, body, end);
            case ROUTER_SOLICITATION -> describeOptions(fields, body, end);
            case ROUTER_ADVERTISEMENT -> {
                fields.add("Hop limit for hosts", Integer.toString(bytes.u8(offset + 4)), offset + 4, 1);
                int flags = bytes.u8(offset + 5);
                fields.add("Flags", routerFlags(flags), offset + 5, 1);
                fields.add("Router lifetime", bytes.u16(offset + 6) + " s", offset + 6, 2);
                fields.add("Reachable time", bytes.u32(offset + 8) + " ms", offset + 8, 4);
                fields.add("Retransmission timer", bytes.u32(offset + 12) + " ms", offset + 12, 4);
                describeOptions(fields, body, end);
            }
            case NEIGHBOR_SOLICITATION -> {
                fields.add("Target address", target(bytes, offset), offset + 8, 16);
                describeOptions(fields, body, end);
            }
            case NEIGHBOR_ADVERTISEMENT -> {
                fields.add("Flags", advertisementFlags(bytes.u8(offset + 4)), offset + 4, 1);
                fields.add("Target address", target(bytes, offset), offset + 8, 16);
                describeOptions(fields, body, end);
            }
            case REDIRECT -> {
                fields.add("Target address", target(bytes, offset), offset + 8, 16);
                fields.add("Destination address",
                        Address.ipv6Text(bytes.i64(offset + 24), bytes.i64(offset + 32)), offset + 24, 16);
                describeOptions(fields, body, end);
            }
            default -> {
                fields.add("Rest of header", "0x" + bytes.hex(offset + 4, 4), offset + 4, 4);
                fields.add("Data", Layers.bytes(end - body), body, end - body);
            }
        }
        return Layers.of(frame, layer, bytes.has(offset, 2) ? summary(type, code) : "", fields);
    }

    private static String target(Octets bytes, int offset) {
        return Address.ipv6Text(bytes.i64(offset + 8), bytes.i64(offset + 16));
    }

    private static String routerFlags(int flags) {
        StringBuilder text = new StringBuilder();
        append(text, (flags & 0x80) != 0, "Managed address configuration");
        append(text, (flags & 0x40) != 0, "Other configuration");
        return text.isEmpty() ? "None" : text.toString();
    }

    private static String advertisementFlags(int flags) {
        StringBuilder text = new StringBuilder();
        append(text, (flags & 0x80) != 0, "Router");
        append(text, (flags & 0x40) != 0, "Solicited");
        append(text, (flags & 0x20) != 0, "Override");
        return text.isEmpty() ? "None" : text.toString();
    }

    private static void append(StringBuilder text, boolean set, String name) {
        if (set) {
            if (!text.isEmpty()) {
                text.append(", ");
            }
            text.append(name);
        }
    }

    private static void describeOptions(FieldList fields, int offset, int end) {
        Octets bytes = fields.bytes();
        int cursor = offset;
        for (int count = 0; count < MAX_OPTIONS && end - cursor >= 2; count++) {
            int type = bytes.u8(cursor);
            int length = bytes.u8(cursor + 1) * 8;
            if (length == 0 || length > end - cursor) {
                fields.add("Option", "invalid length, " + Layers.bytes(end - cursor) + " left", cursor, end - cursor);
                return;
            }
            fields.add(optionName(type), optionValue(bytes, type, cursor, length), cursor, length);
            cursor += length;
        }
    }

    private static String optionName(int type) {
        return switch (type) {
            case OPTION_SOURCE_LINK_ADDRESS -> "Source link-layer address";
            case OPTION_TARGET_LINK_ADDRESS -> "Target link-layer address";
            case 3 -> "Prefix information";
            case 4 -> "Redirected header";
            case 5 -> "MTU";
            case 14 -> "Nonce";
            case 24 -> "Route information";
            case 25 -> "Recursive DNS server";
            case 31 -> "DNS search list";
            default -> "Option " + type;
        };
    }

    private static String optionValue(Octets bytes, int type, int offset, int length) {
        if ((type == OPTION_SOURCE_LINK_ADDRESS || type == OPTION_TARGET_LINK_ADDRESS) && length == 8) {
            return Address.macText(bytes.u48(offset + 2));
        }
        if (type == 3 && length == 32) {
            return Address.ipv6Text(bytes.i64(offset + 16), bytes.i64(offset + 24)) + "/" + bytes.u8(offset + 2);
        }
        if (type == 5 && length == 8) {
            return Long.toString(bytes.u32(offset + 4));
        }
        if (type == 25 && length >= 24) {
            return Address.ipv6Text(bytes.i64(offset + 8), bytes.i64(offset + 16));
        }
        return Layers.bytes(length - 2);
    }

    /** The MAC address in the first option of the given type, or null. */
    private static String linkAddress(Octets bytes, int offset, int end, int wanted) {
        int cursor = offset;
        for (int count = 0; count < MAX_OPTIONS && end - cursor >= 2; count++) {
            int length = bytes.u8(cursor + 1) * 8;
            if (length == 0 || length > end - cursor) {
                return null;
            }
            if (bytes.u8(cursor) == wanted && length == 8) {
                return Address.macText(bytes.u48(cursor + 2));
            }
            cursor += length;
        }
        return null;
    }

    private static String summary(int type, int code) {
        String codeName = codeName(type, code);
        return codeName.isEmpty() ? typeName(type) : typeName(type) + " (" + codeName + ")";
    }

    static String info(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        int end = offset + frame.layerLength(layer);
        if (!bytes.has(offset, 2)) {
            return "ICMPv6, incomplete";
        }
        int type = bytes.u8(offset);
        String text = summary(type, bytes.u8(offset + 1));
        if (frame.layerState(layer) != LayerState.COMPLETE) {
            return text;
        }
        int options = offset + bodyOffset(type);
        switch (type) {
            case ECHO_REQUEST, ECHO_REPLY -> {
                text += " id=" + Layers.hex16(bytes.u16(offset + 4)) + ", seq=" + bytes.u16(offset + 6);
                if (frame.hopLimit >= 0) {
                    text += ", hop limit=" + frame.hopLimit;
                }
            }
            case NEIGHBOR_SOLICITATION -> {
                text += " for " + target(bytes, offset);
                String from = linkAddress(bytes, options, end, OPTION_SOURCE_LINK_ADDRESS);
                if (from != null) {
                    text += " from " + from;
                }
            }
            case NEIGHBOR_ADVERTISEMENT -> {
                int flags = bytes.u8(offset + 4);
                StringBuilder flagText = new StringBuilder();
                append(flagText, (flags & 0x80) != 0, "rtr");
                append(flagText, (flags & 0x40) != 0, "sol");
                append(flagText, (flags & 0x20) != 0, "ovr");
                text += " " + target(bytes, offset);
                if (!flagText.isEmpty()) {
                    text += " (" + flagText + ")";
                }
                String at = linkAddress(bytes, options, end, OPTION_TARGET_LINK_ADDRESS);
                if (at != null) {
                    text += " is at " + at;
                }
            }
            case ROUTER_SOLICITATION, ROUTER_ADVERTISEMENT -> {
                String from = linkAddress(bytes, options, end, OPTION_SOURCE_LINK_ADDRESS);
                if (from != null) {
                    text += " from " + from;
                }
            }
            default -> {
            }
        }
        return text;
    }

    private static String typeName(int type) {
        return switch (type) {
            case UNREACHABLE -> "Destination unreachable";
            case PACKET_TOO_BIG -> "Packet too big";
            case TIME_EXCEEDED -> "Time exceeded";
            case PARAMETER_PROBLEM -> "Parameter problem";
            case ECHO_REQUEST -> "Echo (ping) request";
            case ECHO_REPLY -> "Echo (ping) reply";
            case 130 -> "Multicast Listener Query";
            case 131 -> "Multicast Listener Report";
            case 132 -> "Multicast Listener Done";
            case ROUTER_SOLICITATION -> "Router Solicitation";
            case ROUTER_ADVERTISEMENT -> "Router Advertisement";
            case NEIGHBOR_SOLICITATION -> "Neighbor Solicitation";
            case NEIGHBOR_ADVERTISEMENT -> "Neighbor Advertisement";
            case REDIRECT -> "Redirect";
            case 143 -> "Multicast Listener Report Message v2";
            default -> "Type " + type;
        };
    }

    private static String codeName(int type, int code) {
        if (type == UNREACHABLE) {
            return switch (code) {
                case 0 -> "No route to destination";
                case 1 -> "Administratively prohibited";
                case 2 -> "Beyond scope of source address";
                case 3 -> "Address unreachable";
                case 4 -> "Port unreachable";
                case 5 -> "Source address failed policy";
                case 6 -> "Reject route to destination";
                default -> "";
            };
        }
        if (type == TIME_EXCEEDED) {
            return code == 0 ? "Hop limit exceeded in transit" : code == 1 ? "Fragment reassembly time exceeded" : "";
        }
        return "";
    }
}
