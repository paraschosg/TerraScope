package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketLayer;

/** Address Resolution Protocol. */
final class Arp {

    private static final int REQUEST = 1;
    private static final int REPLY = 2;

    private Arp() {
    }

    static void scan(Frame frame, int offset, int end) {
        Octets bytes = frame.bytes;
        int present = end - offset;
        int length = 8 + 2 * (bytes.u8(offset + 4) + bytes.u8(offset + 5));
        if (present < 8 || present < length) {
            frame.layer(Protocol.ARP, offset, present, LayerState.CUT);
            return;
        }
        frame.layer(Protocol.ARP, offset, length, LayerState.COMPLETE);
        frame.trailerOffset = offset + length;
        if (frame.fields != null) {
            frame.fields.number(FieldKey.ARP_OPCODE, bytes.u16(offset + 6));
        }
    }

    /** True for the only combination seen on today's networks: MAC addresses resolving IPv4. */
    private static boolean ethernetIpv4(Octets bytes, int offset) {
        return bytes.u16(offset) == 1 && bytes.u16(offset + 2) == Ethernet.TYPE_IPV4
                && bytes.u8(offset + 4) == 6 && bytes.u8(offset + 5) == 4;
    }

    static PacketLayer describe(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        FieldList fields = new FieldList(bytes);
        int hardwareLength = bytes.u8(offset + 4);
        int protocolLength = bytes.u8(offset + 5);
        int operation = bytes.u16(offset + 6);
        fields.add("Hardware type", bytes.u16(offset) == 1 ? "Ethernet (1)" : Integer.toString(bytes.u16(offset)),
                offset, 2);
        fields.add("Protocol type", WellKnown.etherType(bytes.u16(offset + 2)), offset + 2, 2);
        fields.add("Hardware size", Integer.toString(hardwareLength), offset + 4, 1);
        fields.add("Protocol size", Integer.toString(protocolLength), offset + 5, 1);
        fields.number("Opcode", operationName(operation) + " (" + operation + ")", offset + 6, 2,
                FieldKey.ARP_OPCODE, operation);
        int senderHardware = offset + 8;
        int senderProtocol = senderHardware + hardwareLength;
        int targetHardware = senderProtocol + protocolLength;
        int targetProtocol = targetHardware + hardwareLength;
        if (ethernetIpv4(bytes, offset)) {
            fields.add("Sender MAC address", Address.macText(bytes.u48(senderHardware)), senderHardware, 6);
            fields.add("Sender IP address", Address.ipv4Text(bytes.u32(senderProtocol)), senderProtocol, 4);
            fields.add("Target MAC address", Address.macText(bytes.u48(targetHardware)), targetHardware, 6);
            fields.add("Target IP address", Address.ipv4Text(bytes.u32(targetProtocol)), targetProtocol, 4);
        } else {
            fields.add("Sender hardware address", bytes.hex(senderHardware, hardwareLength), senderHardware,
                    hardwareLength);
            fields.add("Sender protocol address", bytes.hex(senderProtocol, protocolLength), senderProtocol,
                    protocolLength);
            fields.add("Target hardware address", bytes.hex(targetHardware, hardwareLength), targetHardware,
                    hardwareLength);
            fields.add("Target protocol address", bytes.hex(targetProtocol, protocolLength), targetProtocol,
                    protocolLength);
        }
        return Layers.of(frame, layer, bytes.has(offset, 8) ? operationName(operation) : "", fields);
    }

    private static String operationName(int operation) {
        return switch (operation) {
            case REQUEST -> "request";
            case REPLY -> "reply";
            case 3 -> "reverse request";
            case 4 -> "reverse reply";
            default -> "operation " + operation;
        };
    }

    static String info(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        if (frame.layerState(layer) != LayerState.COMPLETE) {
            return "ARP, incomplete";
        }
        int operation = bytes.u16(offset + 6);
        if (!ethernetIpv4(bytes, offset)) {
            return "ARP " + operationName(operation) + ", hardware type " + bytes.u16(offset) + ", protocol type "
                    + Layers.hex16(bytes.u16(offset + 2));
        }
        long senderAddress = bytes.u32(offset + 14);
        long targetAddress = bytes.u32(offset + 24);
        String sender = Address.ipv4Text(senderAddress);
        String target = Address.ipv4Text(targetAddress);
        if (operation == REQUEST) {
            if (senderAddress == targetAddress) {
                return "Gratuitous ARP for " + target + " (Request)";
            }
            return senderAddress == 0
                    ? "Who has " + target + "? (ARP Probe)"
                    : "Who has " + target + "? Tell " + sender;
        }
        if (operation == REPLY) {
            return senderAddress == targetAddress
                    ? "Gratuitous ARP for " + sender + " (Reply)"
                    : sender + " is at " + Address.macText(bytes.u48(offset + 8));
        }
        return "ARP " + operationName(operation);
    }
}
