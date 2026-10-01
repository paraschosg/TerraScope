package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketLayer;

/** Ethernet II and IEEE 802.3 frames, 802.1Q tags and the LLC header of 802.3 frames. */
final class Ethernet {

    static final int TYPE_IPV4 = 0x0800;
    static final int TYPE_ARP = 0x0806;
    static final int TYPE_IPV6 = 0x86dd;
    private static final int TYPE_VLAN = 0x8100;
    private static final int TYPE_PROVIDER_VLAN = 0x88a8;
    private static final int SMALLEST_TYPE = 0x0600;
    private static final int HEADER = 14;
    private static final int MAX_TAGS = 2;

    private Ethernet() {
    }

    static void scan(Frame frame) {
        Octets bytes = frame.bytes;
        int limit = frame.capturedLength;
        if (!bytes.has(0, HEADER)) {
            frame.layer(Protocol.ETHERNET, 0, limit, LayerState.CUT);
            return;
        }
        frame.hasMac = true;
        frame.destinationMac = bytes.u48(0);
        frame.sourceMac = bytes.u48(6);
        frame.addressKind = AddressKind.MAC;
        frame.sourceLow = frame.sourceMac;
        frame.destinationLow = frame.destinationMac;
        int type = bytes.u16(12);
        frame.layer(Protocol.ETHERNET, 0, HEADER, LayerState.COMPLETE);
        if (frame.fields != null) {
            frame.fields.address(FieldKey.ETH_DST, 0, frame.destinationMac);
            frame.fields.address(FieldKey.ETH_SRC, 0, frame.sourceMac);
            if (type >= SMALLEST_TYPE) {
                frame.fields.number(FieldKey.ETH_TYPE, type);
            }
        }
        int offset = HEADER;
        for (int tags = 0; (type == TYPE_VLAN || type == TYPE_PROVIDER_VLAN) && tags < MAX_TAGS; tags++) {
            if (!bytes.has(offset, 4)) {
                frame.layer(Protocol.VLAN, offset, limit - offset, LayerState.CUT);
                return;
            }
            type = bytes.u16(offset + 2);
            frame.layer(Protocol.VLAN, offset, 4, LayerState.COMPLETE);
            offset += 4;
        }
        if (type < SMALLEST_TYPE) {
            scanLlc(frame, offset, Math.min(limit, offset + type));
            return;
        }
        network(frame, type, offset, limit);
    }

    private static void scanLlc(Frame frame, int offset, int end) {
        Octets bytes = frame.bytes;
        frame.trailerOffset = end;
        if (end - offset < 3) {
            frame.layer(Protocol.LLC, offset, end - offset, LayerState.CUT);
            return;
        }
        boolean snap = bytes.u8(offset) == 0xaa && bytes.u8(offset + 1) == 0xaa && bytes.u8(offset + 2) == 0x03;
        if (!snap) {
            frame.layer(Protocol.LLC, offset, 3, LayerState.COMPLETE);
            return;
        }
        if (end - offset < 8) {
            frame.layer(Protocol.LLC, offset, end - offset, LayerState.CUT);
            return;
        }
        frame.layer(Protocol.LLC, offset, 8, LayerState.COMPLETE);
        if (bytes.u24(offset + 3) == 0) {
            network(frame, bytes.u16(offset + 6), offset + 8, end);
        }
    }

    /** Hands the bytes behind a link header to the network layer its type names. */
    static void network(Frame frame, int type, int offset, int end) {
        switch (type) {
            case TYPE_IPV4 -> Ipv4.scan(frame, offset, end);
            case TYPE_IPV6 -> Ipv6.scan(frame, offset, end);
            case TYPE_ARP -> Arp.scan(frame, offset, end);
            default -> {
            }
        }
    }

    static PacketLayer describe(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        FieldList fields = new FieldList(bytes);
        Address destination = Address.mac(bytes.u48(0));
        Address source = Address.mac(bytes.u48(6));
        fields.address("Destination", destination, 0, 6, FieldKey.ETH_DST);
        fields.address("Source", source, 6, 6, FieldKey.ETH_SRC);
        int type = bytes.u16(12);
        if (type < SMALLEST_TYPE) {
            fields.add("Length", Layers.bytes(type), 12, 2);
        } else {
            fields.number("Type", WellKnown.etherType(type), 12, 2, FieldKey.ETH_TYPE, type);
        }
        String summary = bytes.has(0, 12) ? "Src: " + source.text() + ", Dst: " + destination.text() : "";
        String title = type < SMALLEST_TYPE && bytes.has(12, 2) ? "IEEE 802.3 Ethernet" : Protocol.ETHERNET.title();
        return Layers.of(frame, layer, title, summary, fields);
    }

    static PacketLayer describeVlan(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        FieldList fields = new FieldList(bytes);
        int control = bytes.u16(offset);
        fields.add("Priority", Integer.toString(control >>> 13), offset, 1);
        fields.add("Drop eligible", (control & 0x1000) != 0 ? "Yes" : "No", offset, 1);
        fields.add("VLAN ID", Integer.toString(control & 0x0fff), offset, 2);
        int type = bytes.u16(offset + 2);
        fields.add(type < SMALLEST_TYPE ? "Length" : "Type",
                type < SMALLEST_TYPE ? Layers.bytes(type) : WellKnown.etherType(type), offset + 2, 2);
        return Layers.of(frame, layer, bytes.has(offset, 2) ? "ID: " + (control & 0x0fff) : "", fields);
    }

    static PacketLayer describeLlc(Frame frame, int layer) {
        int offset = frame.layerOffset(layer);
        Octets bytes = frame.bytes.upTo(offset + frame.layerLength(layer));
        FieldList fields = new FieldList(bytes);
        fields.add("Destination service access point", Layers.hex8(bytes.u8(offset)), offset, 1);
        fields.add("Source service access point", Layers.hex8(bytes.u8(offset + 1)), offset + 1, 1);
        fields.add("Control", Layers.hex8(bytes.u8(offset + 2)), offset + 2, 1);
        if (frame.layerLength(layer) == 8) {
            fields.add("Organisation code", String.format("0x%06x", bytes.u24(offset + 3)), offset + 3, 3);
            fields.add("Type", WellKnown.etherType(bytes.u16(offset + 6)), offset + 6, 2);
        }
        return Layers.of(frame, layer, llcSummary(bytes, offset), fields);
    }

    private static String llcSummary(Octets bytes, int offset) {
        if (!bytes.has(offset, 2)) {
            return "";
        }
        return "DSAP " + Layers.hex8(bytes.u8(offset)) + ", SSAP " + Layers.hex8(bytes.u8(offset + 1));
    }

    /** Info line of a frame whose highest layer is a link layer. */
    static String info(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        return switch (frame.layerProtocol(layer)) {
            case LLC -> "IEEE 802.3, LLC " + llcSummary(bytes, offset);
            case VLAN -> bytes.has(offset, 4)
                    ? "VLAN " + (bytes.u16(offset) & 0x0fff) + ", type " + WellKnown.etherType(bytes.u16(offset + 2))
                    : "VLAN tag";
            default -> bytes.has(12, 2)
                    ? "Ethernet II, type " + WellKnown.etherType(bytes.u16(12))
                    : "Ethernet frame";
        };
    }
}
