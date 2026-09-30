package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketLayer;

import java.util.StringJoiner;

/** Dynamic Host Configuration Protocol and the BOOTP message it extends. */
final class Dhcp {

    static final int SERVER_PORT = 67;
    static final int CLIENT_PORT = 68;
    private static final int FIXED_PART = 236;
    private static final int OPTIONS = 240;
    private static final long MAGIC_COOKIE = 0x63825363L;
    private static final int OPTION_PAD = 0;
    private static final int OPTION_MESSAGE_TYPE = 53;
    private static final int OPTION_END = 255;
    private static final int MAX_OPTIONS = 128;

    private Dhcp() {
    }

    static void scan(Frame frame, int offset, int end) {
        LayerState state = LayerState.COMPLETE;
        if (end - offset < FIXED_PART) {
            state = frame.truncated() ? LayerState.CUT : LayerState.INVALID;
        }
        frame.layer(Protocol.DHCP, offset, end - offset, state);
    }

    private static boolean hasOptions(Octets bytes, int offset, int end) {
        return end - offset >= OPTIONS && bytes.u32(offset + FIXED_PART) == MAGIC_COOKIE;
    }

    /** The value of option 53, or -1 when the message has none. */
    private static int messageType(Octets bytes, int offset, int end) {
        if (!hasOptions(bytes, offset, end)) {
            return -1;
        }
        int cursor = offset + OPTIONS;
        for (int count = 0; count < MAX_OPTIONS && cursor < end; count++) {
            int code = bytes.u8(cursor);
            if (code == OPTION_END) {
                return -1;
            }
            if (code == OPTION_PAD) {
                cursor++;
                continue;
            }
            int length = bytes.u8(cursor + 1);
            if (end - cursor - 2 < length) {
                return -1;
            }
            if (code == OPTION_MESSAGE_TYPE && length == 1) {
                return bytes.u8(cursor + 2);
            }
            cursor += 2 + length;
        }
        return -1;
    }

    static PacketLayer describe(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        int end = offset + frame.layerLength(layer);
        FieldList fields = new FieldList(bytes);
        int operation = bytes.u8(offset);
        fields.add("Message type", operationName(operation) + " (" + operation + ")", offset, 1);
        fields.add("Hardware type", bytes.u8(offset + 1) == 1 ? "Ethernet (1)" : Integer.toString(bytes.u8(offset + 1)),
                offset + 1, 1);
        fields.add("Hardware address length", Integer.toString(bytes.u8(offset + 2)), offset + 2, 1);
        fields.add("Hops", Integer.toString(bytes.u8(offset + 3)), offset + 3, 1);
        fields.add("Transaction ID", String.format("0x%08x", bytes.u32(offset + 4)), offset + 4, 4);
        fields.add("Seconds elapsed", Integer.toString(bytes.u16(offset + 8)), offset + 8, 2);
        fields.add("Flags", (bytes.u16(offset + 10) & 0x8000) != 0 ? "Broadcast" : "Unicast", offset + 10, 2);
        fields.add("Client IP address", Address.ipv4Text(bytes.u32(offset + 12)), offset + 12, 4);
        fields.add("Your (client) IP address", Address.ipv4Text(bytes.u32(offset + 16)), offset + 16, 4);
        fields.add("Next server IP address", Address.ipv4Text(bytes.u32(offset + 20)), offset + 20, 4);
        fields.add("Relay agent IP address", Address.ipv4Text(bytes.u32(offset + 24)), offset + 24, 4);
        fields.add("Client hardware address", clientHardware(bytes, offset), offset + 28, 16);
        fields.add("Server host name", text(bytes, offset + 44, 64), offset + 44, 64);
        fields.add("Boot file name", text(bytes, offset + 108, 128), offset + 108, 128);
        if (hasOptions(bytes, offset, end)) {
            fields.add("Magic cookie", "DHCP", offset + FIXED_PART, 4);
            describeOptions(fields, offset + OPTIONS, end);
        } else if (end - offset > FIXED_PART) {
            fields.add("Vendor-specific area", Layers.bytes(end - offset - FIXED_PART), offset + FIXED_PART,
                    end - offset - FIXED_PART);
        }
        return Layers.of(frame, layer, summary(bytes, offset, end), fields);
    }

    private static String clientHardware(Octets bytes, int offset) {
        boolean ethernet = bytes.u8(offset + 1) == 1 && bytes.u8(offset + 2) == 6;
        return ethernet ? Address.macText(bytes.u48(offset + 28)) : bytes.hex(offset + 28, 16);
    }

    /** A zero-terminated text field; "not given" when it is empty. */
    private static String text(Octets bytes, int offset, int length) {
        int terminator = bytes.indexOf(0, offset, offset + length);
        int used = terminator < 0 ? length : terminator - offset;
        return used == 0 ? "not given" : bytes.ascii(offset, used);
    }

    private static void describeOptions(FieldList fields, int offset, int end) {
        Octets bytes = fields.bytes();
        int cursor = offset;
        for (int count = 0; count < MAX_OPTIONS && cursor < end; count++) {
            int code = bytes.u8(cursor);
            if (code == OPTION_END) {
                fields.add("Option (255) End", "", cursor, 1);
                if (end - cursor > 1) {
                    fields.add("Padding", Layers.bytes(end - cursor - 1), cursor + 1, end - cursor - 1);
                }
                return;
            }
            if (code == OPTION_PAD) {
                cursor++;
                continue;
            }
            int length = bytes.u8(cursor + 1);
            if (end - cursor - 2 < length) {
                fields.add("Option (" + code + ")", "incomplete", cursor, end - cursor);
                return;
            }
            fields.add("Option (" + code + ") " + optionName(code), optionValue(bytes, code, cursor + 2, length),
                    cursor, 2 + length);
            cursor += 2 + length;
        }
    }

    private static String optionName(int code) {
        return switch (code) {
            case 1 -> "Subnet mask";
            case 3 -> "Router";
            case 6 -> "Domain name server";
            case 12 -> "Host name";
            case 15 -> "Domain name";
            case 28 -> "Broadcast address";
            case 42 -> "NTP servers";
            case 43 -> "Vendor-specific information";
            case 50 -> "Requested IP address";
            case 51 -> "IP address lease time";
            case OPTION_MESSAGE_TYPE -> "DHCP message type";
            case 54 -> "DHCP server identifier";
            case 55 -> "Parameter request list";
            case 56 -> "Message";
            case 57 -> "Maximum DHCP message size";
            case 58 -> "Renewal time";
            case 59 -> "Rebinding time";
            case 60 -> "Vendor class identifier";
            case 61 -> "Client identifier";
            case 81 -> "Client fully qualified domain name";
            case 119 -> "Domain search";
            case 121 -> "Classless static route";
            default -> "";
        };
    }

    private static String optionValue(Octets bytes, int code, int offset, int length) {
        return switch (code) {
            case 1, 3, 6, 28, 42, 50, 54 -> length > 0 && length % 4 == 0
                    ? addresses(bytes, offset, length)
                    : Layers.bytes(length);
            case 51, 58, 59 -> length == 4 ? bytes.u32(offset) + " s" : Layers.bytes(length);
            case 12, 15, 56, 60 -> bytes.ascii(offset, length);
            case OPTION_MESSAGE_TYPE -> length == 1 ? messageTypeName(bytes.u8(offset)) : Layers.bytes(length);
            case 55 -> codes(bytes, offset, length);
            case 57 -> length == 2 ? Integer.toString(bytes.u16(offset)) : Layers.bytes(length);
            case 61 -> length == 7 && bytes.u8(offset) == 1
                    ? Address.macText(bytes.u48(offset + 1))
                    : Layers.bytes(length);
            case 81 -> length > 3 ? bytes.ascii(offset + 3, length - 3) : Layers.bytes(length);
            default -> Layers.bytes(length);
        };
    }

    private static String addresses(Octets bytes, int offset, int length) {
        StringJoiner text = new StringJoiner(", ");
        for (int i = 0; i < length; i += 4) {
            text.add(Address.ipv4Text(bytes.u32(offset + i)));
        }
        return text.toString();
    }

    private static String codes(Octets bytes, int offset, int length) {
        StringJoiner text = new StringJoiner(", ");
        for (int i = 0; i < length; i++) {
            text.add(Integer.toString(bytes.u8(offset + i)));
        }
        return text.toString();
    }

    private static String operationName(int operation) {
        return switch (operation) {
            case 1 -> "Boot Request";
            case 2 -> "Boot Reply";
            default -> "Operation " + operation;
        };
    }

    private static String messageTypeName(int type) {
        return switch (type) {
            case 1 -> "Discover";
            case 2 -> "Offer";
            case 3 -> "Request";
            case 4 -> "Decline";
            case 5 -> "ACK";
            case 6 -> "NAK";
            case 7 -> "Release";
            case 8 -> "Inform";
            default -> "Type " + type;
        };
    }

    private static String summary(Octets bytes, int offset, int end) {
        if (!bytes.has(offset, 8)) {
            return "";
        }
        int type = messageType(bytes, offset, end);
        return type < 0 ? operationName(bytes.u8(offset)) : messageTypeName(type);
    }

    static String info(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        int end = offset + frame.layerLength(layer);
        if (!bytes.has(offset, 8)) {
            return "DHCP, incomplete";
        }
        String transaction = " - Transaction ID " + String.format("0x%x", bytes.u32(offset + 4));
        int type = messageType(bytes, offset, end);
        if (type >= 0) {
            return "DHCP " + messageTypeName(type) + transaction;
        }
        String text = operationName(bytes.u8(offset));
        if (bytes.has(offset + 28, 6)) {
            text += " from " + clientHardware(bytes, offset);
        }
        return text + transaction;
    }
}
