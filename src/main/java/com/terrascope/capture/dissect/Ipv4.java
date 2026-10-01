package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketLayer;

/** Internet Protocol version 4. Fragments are recognised but not reassembled. */
final class Ipv4 {

    private static final int MINIMUM_HEADER = 20;
    private static final int MORE_FRAGMENTS = 0x2000;
    private static final int FRAGMENT_OFFSET = 0x1fff;

    private Ipv4() {
    }

    static void scan(Frame frame, int offset, int limit) {
        Octets bytes = frame.bytes;
        int present = limit - offset;
        boolean wrongVersion = present >= 1 && bytes.u8(offset) >>> 4 != 4;
        if (present < MINIMUM_HEADER || wrongVersion) {
            frame.layer(Protocol.IPV4, offset, present, wrongVersion ? LayerState.INVALID : LayerState.CUT);
            return;
        }
        int headerLength = (bytes.u8(offset) & 0x0f) * 4;
        if (headerLength < MINIMUM_HEADER) {
            frame.layer(Protocol.IPV4, offset, present, LayerState.INVALID);
            return;
        }
        frame.addressKind = AddressKind.IPV4;
        frame.sourceHigh = 0;
        frame.destinationHigh = 0;
        frame.sourceLow = bytes.u32(offset + 12);
        frame.destinationLow = bytes.u32(offset + 16);
        frame.hopLimit = bytes.u8(offset + 8);
        frame.ipProtocol = bytes.u8(offset + 9);
        if (frame.fields != null) {
            frame.fields.number(FieldKey.IP_TTL, frame.hopLimit);
            frame.fields.number(FieldKey.IP_PROTO, frame.ipProtocol);
        }
        if (headerLength > present) {
            frame.layer(Protocol.IPV4, offset, present, LayerState.CUT);
            return;
        }
        int total = bytes.u16(offset + 2);
        if (total != 0 && total < headerLength) {
            frame.layer(Protocol.IPV4, offset, headerLength, LayerState.INVALID);
            return;
        }
        LayerState state = LayerState.COMPLETE;
        int end = limit;
        if (total == 0) {
            frame.transportLength = frame.truncated() ? -1 : present - headerLength;
        } else {
            frame.transportLength = total - headerLength;
            if (total <= present) {
                end = offset + total;
            } else if (!frame.truncated()) {
                state = LayerState.INVALID;
            }
        }
        frame.trailerOffset = end;
        frame.layer(Protocol.IPV4, offset, headerLength, state);
        if ((bytes.u16(offset + 6) & (MORE_FRAGMENTS | FRAGMENT_OFFSET)) != 0) {
            frame.fragment = true;
            return;
        }
        Transport.scan(frame, frame.ipProtocol, offset + headerLength, end);
    }

    static PacketLayer describe(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        FieldList fields = new FieldList(bytes);
        int first = bytes.u8(offset);
        int headerLength = (first & 0x0f) * 4;
        fields.add("Version", Integer.toString(first >>> 4), offset, 1);
        fields.add("Header length", Layers.bytes(headerLength), offset, 1);
        int service = bytes.u8(offset + 1);
        fields.add("Differentiated services", Layers.hex8(service) + " (DSCP " + (service >>> 2) + ", ECN "
                + (service & 3) + ")", offset + 1, 1);
        int total = bytes.u16(offset + 2);
        fields.add("Total length", total == 0 ? "0 (set later by segmentation offload)" : Integer.toString(total),
                offset + 2, 2);
        int identification = bytes.u16(offset + 4);
        fields.add("Identification", Layers.hex16(identification) + " (" + identification + ")", offset + 4, 2);
        int fragmentField = bytes.u16(offset + 6);
        fields.add("Flags", flags(fragmentField), offset + 6, 1);
        fields.add("Fragment offset", Integer.toString((fragmentField & FRAGMENT_OFFSET) * 8), offset + 6, 2);
        int timeToLive = bytes.u8(offset + 8);
        fields.number("Time to live", Integer.toString(timeToLive), offset + 8, 1, FieldKey.IP_TTL, timeToLive);
        int protocol = bytes.u8(offset + 9);
        fields.number("Protocol", WellKnown.ipProtocol(protocol), offset + 9, 1, FieldKey.IP_PROTO, protocol);
        fields.add("Header checksum", Layers.hex16(bytes.u16(offset + 10)) + " (not verified)", offset + 10, 2);
        Address source = Address.ipv4(bytes.u32(offset + 12));
        Address destination = Address.ipv4(bytes.u32(offset + 16));
        fields.address("Source address", source, offset + 12, 4, FieldKey.IP_SRC);
        fields.address("Destination address", destination, offset + 16, 4, FieldKey.IP_DST);
        if (headerLength > MINIMUM_HEADER && frame.layerState(layer) != LayerState.INVALID) {
            int options = bytes.available(offset + MINIMUM_HEADER, headerLength - MINIMUM_HEADER);
            fields.add("Options", Layers.bytes(options), offset + MINIMUM_HEADER, options);
        }
        if (frame.layerState(layer) == LayerState.INVALID) {
            fields.derived("Problem", problem(bytes, offset, frame.capturedLength - offset));
        }
        String summary = bytes.has(offset, MINIMUM_HEADER)
                ? "Src: " + source.text() + ", Dst: " + destination.text()
                : "";
        return Layers.of(frame, layer, summary, fields);
    }

    private static String flags(int fragmentField) {
        boolean dontFragment = (fragmentField & 0x4000) != 0;
        boolean moreFragments = (fragmentField & MORE_FRAGMENTS) != 0;
        if (dontFragment && moreFragments) {
            return "Don't fragment, More fragments";
        }
        if (dontFragment) {
            return "Don't fragment";
        }
        return moreFragments ? "More fragments" : "None";
    }

    private static String problem(Octets bytes, int offset, int present) {
        int first = bytes.u8(offset);
        if (first >>> 4 != 4) {
            return "the version is " + (first >>> 4) + ", not 4";
        }
        int headerLength = (first & 0x0f) * 4;
        if (headerLength < MINIMUM_HEADER) {
            return "the header length of " + Layers.bytes(headerLength) + " is below the minimum of 20";
        }
        int total = bytes.u16(offset + 2);
        if (total < headerLength) {
            return "the total length of " + Layers.bytes(total) + " is shorter than the header";
        }
        return "the total length of " + Layers.bytes(total) + " exceeds the " + Layers.bytes(present)
                + " in the packet";
    }

    /** Info line of a packet whose highest recognised layer is IPv4. */
    static String info(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        if (frame.layerState(layer).malformed() && !bytes.has(offset, MINIMUM_HEADER)) {
            return "IPv4, incomplete header";
        }
        if (bytes.u8(offset) >>> 4 != 4 || (bytes.u8(offset) & 0x0f) * 4 < MINIMUM_HEADER) {
            return "IPv4, bogus header";
        }
        int protocol = bytes.u8(offset + 9);
        if (frame.fragment) {
            return "Fragmented IP protocol (proto=" + WellKnown.ipProtocol(protocol) + ", off="
                    + (bytes.u16(offset + 6) & FRAGMENT_OFFSET) * 8 + ", ID="
                    + Layers.hex16(bytes.u16(offset + 4)) + ")";
        }
        return "IP protocol " + WellKnown.ipProtocol(protocol);
    }
}
