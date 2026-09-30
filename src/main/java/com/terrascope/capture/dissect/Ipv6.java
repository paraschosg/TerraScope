package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketLayer;

/** Internet Protocol version 6 and its extension headers. Fragments are not reassembled. */
final class Ipv6 {

    private static final int HEADER = 40;
    private static final int HOP_BY_HOP = 0;
    private static final int ROUTING = 43;
    private static final int FRAGMENT = 44;
    private static final int AUTHENTICATION = 51;
    private static final int NO_NEXT_HEADER = 59;
    private static final int DESTINATION_OPTIONS = 60;
    private static final int MAX_EXTENSIONS = 4;

    private Ipv6() {
    }

    static void scan(Frame frame, int offset, int limit) {
        Octets bytes = frame.bytes;
        int present = limit - offset;
        boolean wrongVersion = present >= 1 && bytes.u8(offset) >>> 4 != 6;
        if (present < HEADER || wrongVersion) {
            frame.layer(Protocol.IPV6, offset, present, wrongVersion ? LayerState.INVALID : LayerState.CUT);
            return;
        }
        frame.addressKind = AddressKind.IPV6;
        frame.sourceHigh = bytes.i64(offset + 8);
        frame.sourceLow = bytes.i64(offset + 16);
        frame.destinationHigh = bytes.i64(offset + 24);
        frame.destinationLow = bytes.i64(offset + 32);
        frame.hopLimit = bytes.u8(offset + 7);
        int payloadLength = bytes.u16(offset + 4);
        LayerState state = LayerState.COMPLETE;
        int end = limit;
        int carried = present - HEADER;
        if (payloadLength != 0) {
            carried = payloadLength;
            if (HEADER + payloadLength <= present) {
                end = offset + HEADER + payloadLength;
            } else if (!frame.truncated()) {
                state = LayerState.INVALID;
            }
        }
        frame.trailerOffset = end;
        frame.layer(Protocol.IPV6, offset, HEADER, state);

        int next = bytes.u8(offset + 6);
        int cursor = offset + HEADER;
        for (int extensions = 0; extension(next) && extensions < MAX_EXTENSIONS; extensions++) {
            int length = extensionLength(bytes, cursor, next);
            if (end - cursor < 8 || end - cursor < length) {
                frame.ipProtocol = next;
                frame.layer(Protocol.IPV6_EXTENSION, cursor, end - cursor, LayerState.CUT);
                return;
            }
            frame.layer(Protocol.IPV6_EXTENSION, cursor, length, LayerState.COMPLETE);
            boolean fragment = next == FRAGMENT && (bytes.u16(cursor + 2) & 0xfff9) != 0;
            next = bytes.u8(cursor);
            cursor += length;
            if (fragment) {
                frame.ipProtocol = next;
                frame.fragment = true;
                return;
            }
        }
        frame.ipProtocol = next;
        frame.transportLength = payloadLength == 0 && frame.truncated()
                ? -1
                : Math.max(0, carried - (cursor - offset - HEADER));
        if (!extension(next) && next != NO_NEXT_HEADER) {
            Transport.scan(frame, next, cursor, end);
        }
    }

    private static boolean extension(int header) {
        return header == HOP_BY_HOP || header == ROUTING || header == FRAGMENT
                || header == AUTHENTICATION || header == DESTINATION_OPTIONS;
    }

    private static int extensionLength(Octets bytes, int offset, int header) {
        return switch (header) {
            case FRAGMENT -> 8;
            case AUTHENTICATION -> (bytes.u8(offset + 1) + 2) * 4;
            default -> (bytes.u8(offset + 1) + 1) * 8;
        };
    }

    static PacketLayer describe(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        FieldList fields = new FieldList(bytes);
        long first = bytes.u32(offset);
        fields.add("Version", Long.toString(first >>> 28), offset, 1);
        fields.add("Traffic class", Layers.hex8((int) (first >>> 20 & 0xff)), offset, 2);
        fields.add("Flow label", String.format("0x%05x", first & 0xfffff), offset + 1, 3);
        int payloadLength = bytes.u16(offset + 4);
        fields.add("Payload length", payloadLength == 0 ? "0 (set later by segmentation offload, or a jumbogram)"
                : Integer.toString(payloadLength), offset + 4, 2);
        fields.add("Next header", WellKnown.ipProtocol(bytes.u8(offset + 6)), offset + 6, 1);
        fields.add("Hop limit", Integer.toString(bytes.u8(offset + 7)), offset + 7, 1);
        Address source = Address.ipv6(bytes.i64(offset + 8), bytes.i64(offset + 16));
        Address destination = Address.ipv6(bytes.i64(offset + 24), bytes.i64(offset + 32));
        fields.address("Source address", source, offset + 8, 16, FieldKey.IPV6_SRC);
        fields.address("Destination address", destination, offset + 24, 16, FieldKey.IPV6_DST);
        if (frame.layerState(layer) == LayerState.INVALID) {
            fields.derived("Problem", first >>> 28 != 6 && bytes.has(offset, 1)
                    ? "the version is " + (first >>> 28) + ", not 6"
                    : "the payload length of " + Layers.bytes(payloadLength) + " exceeds the "
                            + Layers.bytes(Math.max(0, frame.capturedLength - offset - HEADER)) + " in the packet");
        }
        String summary = bytes.has(offset, HEADER)
                ? "Src: " + source.text() + ", Dst: " + destination.text()
                : "";
        return Layers.of(frame, layer, summary, fields);
    }

    static PacketLayer describeExtension(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        int header = extensionType(frame, layer);
        FieldList fields = new FieldList(bytes);
        fields.add("Next header", WellKnown.ipProtocol(bytes.u8(offset)), offset, 1);
        if (header == FRAGMENT) {
            int field = bytes.u16(offset + 2);
            fields.add("Fragment offset", Integer.toString((field >>> 3) * 8), offset + 2, 2);
            fields.add("More fragments", (field & 1) != 0 ? "Yes" : "No", offset + 3, 1);
            fields.add("Identification", String.format("0x%08x", bytes.u32(offset + 4)), offset + 4, 4);
        } else {
            int length = extensionLength(bytes, offset, header);
            fields.add("Length", Layers.bytes(length), offset + 1, 1);
            fields.add(header == ROUTING ? "Routing data" : "Options", Layers.bytes(Math.max(0, length - 2)),
                    offset + 2, bytes.available(offset + 2, length - 2));
        }
        return Layers.of(frame, layer, extensionTitle(header), "", fields);
    }

    /** The kind of an extension header is written in the header before it. */
    private static int extensionType(Frame frame, int layer) {
        int before = layer - 1;
        int offset = frame.layerOffset(before);
        return frame.bytes.u8(frame.layerProtocol(before) == Protocol.IPV6 ? offset + 6 : offset);
    }

    private static String extensionTitle(int header) {
        return switch (header) {
            case HOP_BY_HOP -> "IPv6 Hop-by-Hop Options";
            case ROUTING -> "IPv6 Routing Header";
            case FRAGMENT -> "IPv6 Fragment Header";
            case AUTHENTICATION -> "IPv6 Authentication Header";
            default -> "IPv6 Destination Options";
        };
    }

    /** Info line of a packet whose highest recognised layer is IPv6 or one of its extensions. */
    static String info(Frame frame) {
        int layer = frame.layerOf(Protocol.IPV6);
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        if (!bytes.has(offset, HEADER)) {
            return bytes.has(offset, 1) && bytes.u8(offset) >>> 4 != 6 ? "IPv6, bogus header" : "IPv6, incomplete header";
        }
        if (frame.fragment) {
            int fragmentLayer = lastExtension(frame);
            int fragmentOffset = frame.layerOffset(fragmentLayer);
            return "IPv6 fragment (proto=" + WellKnown.ipProtocol(frame.ipProtocol) + ", off="
                    + (bytes.u16(fragmentOffset + 2) >>> 3) * 8 + ", ID="
                    + String.format("0x%08x", bytes.u32(fragmentOffset + 4)) + ")";
        }
        return frame.ipProtocol == NO_NEXT_HEADER
                ? "IPv6 no next header"
                : "IP protocol " + WellKnown.ipProtocol(frame.ipProtocol);
    }

    private static int lastExtension(Frame frame) {
        int last = -1;
        for (int i = 0; i < frame.layerCount; i++) {
            if (frame.layerProtocols[i] == Protocol.IPV6_EXTENSION) {
                last = i;
            }
        }
        return last;
    }
}
