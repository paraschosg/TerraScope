package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketLayer;

/** Internet Group Management Protocol, versions 1 to 3. The layer covers the whole message. */
final class Igmp {

    private static final int HEADER = 8;
    private static final int QUERY = 0x11;
    private static final int REPORT_V1 = 0x12;
    private static final int REPORT_V2 = 0x16;
    private static final int LEAVE = 0x17;
    private static final int REPORT_V3 = 0x22;
    private static final int CHANGE_TO_INCLUDE = 3;
    private static final int CHANGE_TO_EXCLUDE = 4;
    private static final int RECORDS_IN_INFO = 3;
    private static final int MAX_RECORDS = 256;

    private Igmp() {
    }

    static void scan(Frame frame, int offset, int end) {
        int present = end - offset;
        frame.layer(Protocol.IGMP, offset, present, present < HEADER ? LayerState.CUT : LayerState.COMPLETE);
    }

    /** A group record of a version 3 report. */
    private record GroupRecord(int offset, int length, int type, int sources, long group) {

        String text() {
            String address = Address.ipv4Text(group);
            if (sources == 0 && type == CHANGE_TO_EXCLUDE) {
                return "Join group " + address + " for any sources";
            }
            if (sources == 0 && type == CHANGE_TO_INCLUDE) {
                return "Leave group " + address;
            }
            return "Group " + address + ", " + typeName() + ", " + sources + (sources == 1 ? " source" : " sources");
        }

        private String typeName() {
            return switch (type) {
                case 1 -> "include mode";
                case 2 -> "exclude mode";
                case CHANGE_TO_INCLUDE -> "change to include mode";
                case CHANGE_TO_EXCLUDE -> "change to exclude mode";
                case 5 -> "allow new sources";
                case 6 -> "block old sources";
                default -> "record type " + type;
            };
        }
    }

    /** The record at {@code offset}, or null when it does not fit before {@code end}. */
    private static GroupRecord record(Octets bytes, int offset, int end) {
        if (end - offset < 8) {
            return null;
        }
        int sources = bytes.u16(offset + 2);
        int length = 8 + sources * 4 + bytes.u8(offset + 1) * 4;
        if (length > end - offset) {
            return null;
        }
        return new GroupRecord(offset, length, bytes.u8(offset), sources, bytes.u32(offset + 4));
    }

    static PacketLayer describe(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        int end = offset + frame.layerLength(layer);
        FieldList fields = new FieldList(bytes);
        int type = bytes.u8(offset);
        fields.add("Type", Layers.hex8(type) + " (" + typeName(type, end - offset) + ")", offset, 1);
        if (type == REPORT_V3) {
            fields.add("Checksum", Layers.hex16(bytes.u16(offset + 2)) + " (not verified)", offset + 2, 2);
            fields.add("Group records", Integer.toString(bytes.u16(offset + 6)), offset + 6, 2);
            int cursor = offset + HEADER;
            int announced = bytes.u16(offset + 6);
            for (int i = 0; i < Math.min(announced, MAX_RECORDS); i++) {
                GroupRecord record = record(bytes, cursor, end);
                if (record == null) {
                    fields.add("Group record", "incomplete", cursor, end - cursor);
                    break;
                }
                fields.add("Group record", record.text(), record.offset(), record.length());
                cursor += record.length();
            }
        } else {
            fields.add("Maximum response time", bytes.u8(offset + 1) / 10.0 + " s", offset + 1, 1);
            fields.add("Checksum", Layers.hex16(bytes.u16(offset + 2)) + " (not verified)", offset + 2, 2);
            fields.add("Group address", Address.ipv4Text(bytes.u32(offset + 4)), offset + 4, 4);
            if (type == QUERY && end - offset >= 12) {
                fields.add("Robustness", Integer.toString(bytes.u8(offset + 8) & 7), offset + 8, 1);
                fields.add("Query interval code", Integer.toString(bytes.u8(offset + 9)), offset + 9, 1);
                int sources = bytes.u16(offset + 10);
                fields.add("Sources", Integer.toString(sources), offset + 10, 2);
                fields.add("Source addresses", Layers.bytes(end - offset - 12), offset + 12, end - offset - 12);
            }
        }
        return Layers.of(frame, layer, bytes.has(offset, 1) ? typeName(type, end - offset) : "", fields);
    }

    private static String typeName(int type, int length) {
        return switch (type) {
            case QUERY -> length >= 12 ? "Membership Query, version 3" : "Membership Query";
            case REPORT_V1 -> "Membership Report, version 1";
            case REPORT_V2 -> "Membership Report, version 2";
            case LEAVE -> "Leave Group";
            case REPORT_V3 -> "Membership Report, version 3";
            default -> "Type " + Layers.hex8(type);
        };
    }

    static String info(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        int end = offset + frame.layerLength(layer);
        if (frame.layerState(layer) != LayerState.COMPLETE) {
            return "IGMP, incomplete";
        }
        int type = bytes.u8(offset);
        String group = Address.ipv4Text(bytes.u32(offset + 4));
        return switch (type) {
            case QUERY -> bytes.u32(offset + 4) == 0
                    ? "Membership Query, general"
                    : "Membership Query, specific for group " + group;
            case REPORT_V1, REPORT_V2 -> "Membership Report group " + group;
            case LEAVE -> "Leave Group " + group;
            case REPORT_V3 -> reportInfo(bytes, offset, end);
            default -> "IGMP type " + Layers.hex8(type);
        };
    }

    private static String reportInfo(Octets bytes, int offset, int end) {
        StringBuilder text = new StringBuilder("Membership Report");
        int announced = bytes.u16(offset + 6);
        int cursor = offset + HEADER;
        for (int i = 0; i < Math.min(announced, RECORDS_IN_INFO); i++) {
            GroupRecord record = record(bytes, cursor, end);
            if (record == null) {
                break;
            }
            text.append(" / ").append(record.text());
            cursor += record.length();
        }
        if (announced > RECORDS_IN_INFO) {
            text.append(" / …");
        }
        return text.toString();
    }
}
