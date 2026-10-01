package com.terrascope.capture.dissect;

import com.terrascope.capture.dissect.DnsMessage.Flavor;
import com.terrascope.capture.dissect.DnsMessage.Question;
import com.terrascope.capture.dissect.DnsMessage.ResourceRecord;
import com.terrascope.model.capture.PacketLayer;
import com.terrascope.model.capture.PacketNote;

import java.util.List;

/**
 * The name services that share the DNS message format: DNS over UDP and TCP, mDNS, LLMNR and
 * NBNS. Over TCP the layer starts with the two-byte length that precedes the message.
 */
final class Dns {

    private static final int ITEMS_IN_INFO = 4;
    private static final int TCP_PREFIX = 2;

    private Dns() {
    }

    /**
     * Records the payload in {@code [offset, end)} as a message of {@code protocol}.
     *
     * @return false when the bytes cannot be such a message; the payload then stays plain data
     */
    static boolean scan(Frame frame, Protocol protocol, int offset, int end) {
        Octets bytes = frame.bytes;
        int start = offset;
        int messageEnd = end;
        boolean continues = false;
        if (frame.tcp()) {
            int announced = bytes.u16(offset);
            if (end - offset < TCP_PREFIX || announced < DnsMessage.HEADER) {
                return false;
            }
            start = offset + TCP_PREFIX;
            continues = announced > end - start;
            messageEnd = continues ? end : start + announced;
        }
        DnsMessage message = DnsMessage.parse(bytes, start, messageEnd, flavor(protocol), false);
        LayerState state = LayerState.COMPLETE;
        if (!message.complete()) {
            if (frame.tcp() && !continues) {
                return false;
            }
            state = continues ? LayerState.CONTINUES : frame.truncated() ? LayerState.CUT : LayerState.INVALID;
        }
        frame.layer(protocol, offset, messageEnd - offset, state);
        if (protocol != Protocol.NBNS && message.hasHeader()) {
            if (message.response() && message.replyCode() != 0) {
                frame.note(PacketNote.DNS_ERROR);
            }
            if (frame.fields != null) {
                frame.fields.flag(FieldKey.DNS_FLAGS_RESPONSE, message.response());
                frame.fields.number(FieldKey.DNS_FLAGS_RCODE, message.replyCode());
                for (Question question : message.questions()) {
                    frame.fields.text(FieldKey.DNS_QRY_NAME, question.name());
                }
            }
        }
        return true;
    }

    private static Flavor flavor(Protocol protocol) {
        return switch (protocol) {
            case MDNS -> Flavor.MDNS;
            case LLMNR -> Flavor.LLMNR;
            case NBNS -> Flavor.NBNS;
            default -> Flavor.DNS;
        };
    }

    private static DnsMessage message(Frame frame, int layer, boolean records) {
        int offset = frame.layerOffset(layer);
        int end = offset + frame.layerLength(layer);
        int start = frame.tcp() ? offset + TCP_PREFIX : offset;
        return DnsMessage.parse(frame.bytes, start, end, flavor(frame.layerProtocol(layer)), records);
    }

    static PacketLayer describe(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        DnsMessage message = message(frame, layer, true);
        boolean filterable = message.flavor() != Flavor.NBNS;
        int offset = message.offset();
        FieldList fields = new FieldList(bytes);
        if (frame.tcp()) {
            fields.add("Length", Integer.toString(bytes.u16(offset - TCP_PREFIX)), offset - TCP_PREFIX, TCP_PREFIX);
        }
        fields.add("Transaction ID", Layers.hex16(message.id()), offset, 2);
        fields.group("Flags", Layers.hex16(message.flags()) + " (" + operation(message) + ")", offset + 2, 2,
                flagFields(bytes, message, filterable));
        fields.add("Questions", Integer.toString(message.count(0)), offset + 4, 2);
        fields.add("Answer records", Integer.toString(message.count(1)), offset + 6, 2);
        fields.add("Authority records", Integer.toString(message.count(2)), offset + 8, 2);
        fields.add("Additional records", Integer.toString(message.count(3)), offset + 10, 2);
        for (Question question : message.questions()) {
            FieldList parts = new FieldList(bytes);
            if (filterable) {
                parts.text("Name", question.name(), question.offset(), question.nameLength(), FieldKey.DNS_QRY_NAME,
                        question.name());
            } else {
                parts.add("Name", question.name(), question.offset(), question.nameLength());
            }
            int behindName = question.offset() + question.nameLength();
            parts.add("Type", message.typeName(question.type()) + " (" + question.type() + ")", behindName, 2);
            parts.add("Class", DnsMessage.className(question.recordClass()), behindName + 2, 2);
            if (message.flavor() == Flavor.MDNS) {
                parts.add("Unicast response wanted", question.unicastResponse() ? "Yes" : "No", behindName + 2, 1);
            }
            fields.group("Query", question.name() + ": type " + message.typeName(question.type()) + ", class "
                    + DnsMessage.className(question.recordClass()), question.offset(), question.length(), parts);
        }
        describeRecords(fields, message, "Answer", message.answers());
        describeRecords(fields, message, "Authority", message.authorities());
        describeRecords(fields, message, "Additional record", message.additionals());
        int behind = message.parsedEnd();
        int layerEnd = frame.layerOffset(layer) + frame.layerLength(layer);
        if (behind < layerEnd) {
            fields.add(message.complete() ? "Trailing data" : "Undecoded", Layers.bytes(layerEnd - behind), behind,
                    layerEnd - behind);
        }
        return Layers.of(frame, layer, message.hasHeader() ? operation(message) : "", fields);
    }

    private static FieldList flagFields(Octets bytes, DnsMessage message, boolean filterable) {
        FieldList fields = new FieldList(bytes);
        int offset = message.offset() + 2;
        int flags = message.flags();
        String direction = message.response() ? "Message is a response" : "Message is a query";
        if (filterable) {
            fields.number("Response", direction, offset, 1, FieldKey.DNS_FLAGS_RESPONSE, message.response() ? 1 : 0);
        } else {
            fields.add("Response", direction, offset, 1);
        }
        fields.add("Opcode", operationName(message) + " (" + message.opcode() + ")", offset, 1);
        if (message.flavor() == Flavor.LLMNR) {
            fields.add("Conflict", yes(flags, 0x0400), offset, 1);
            fields.add("Truncated", yes(flags, 0x0200), offset, 1);
            fields.add("Tentative", yes(flags, 0x0100), offset, 1);
        } else {
            fields.add("Authoritative", yes(flags, 0x0400), offset, 1);
            fields.add("Truncated", yes(flags, 0x0200), offset, 1);
            fields.add("Recursion desired", yes(flags, 0x0100), offset, 1);
            fields.add("Recursion available", yes(flags, 0x0080), offset + 1, 1);
        }
        String code = DnsMessage.replyCodeName(message.replyCode()) + " (" + message.replyCode() + ")";
        if (filterable) {
            fields.number("Reply code", code, offset + 1, 1, FieldKey.DNS_FLAGS_RCODE, message.replyCode());
        } else {
            fields.add("Reply code", code, offset + 1, 1);
        }
        return fields;
    }

    private static String yes(int flags, int mask) {
        return (flags & mask) != 0 ? "Yes" : "No";
    }

    private static void describeRecords(FieldList fields, DnsMessage message, String title,
                                        List<ResourceRecord> records) {
        Octets bytes = fields.bytes();
        for (ResourceRecord record : records) {
            FieldList parts = new FieldList(bytes);
            int behindName = record.offset() + record.nameLength();
            boolean option = record.type() == DnsMessage.TYPE_OPT && message.flavor() != Flavor.NBNS;
            boolean multicast = message.flavor() == Flavor.MDNS;
            int recordClass = multicast ? record.recordClass() & 0x7fff : record.recordClass();
            parts.add("Name", record.name(), record.offset(), record.nameLength());
            parts.add("Type", message.typeName(record.type()) + " (" + record.type() + ")", behindName, 2);
            if (option) {
                parts.add("UDP payload size", Integer.toString(record.recordClass()), behindName + 2, 2);
                parts.add("Extended flags", String.format("0x%08x", record.timeToLive()), behindName + 4, 4);
            } else {
                parts.add("Class", DnsMessage.className(recordClass), behindName + 2, 2);
                if (multicast) {
                    parts.add("Cache flush", (record.recordClass() & 0x8000) != 0 ? "Yes" : "No", behindName + 2, 1);
                }
                parts.add("Time to live", record.timeToLive() + " s", behindName + 4, 4);
            }
            parts.add("Data length", Integer.toString(record.dataLength()), behindName + 8, 2);
            parts.add("Data", record.data(), record.dataOffset(), record.dataLength());
            String summary = option
                    ? "EDNS options"
                    : record.name() + ": type " + message.typeName(record.type()) + ", " + record.data();
            fields.group(title, summary, record.offset(), record.length(), parts);
        }
    }

    private static String operationName(DnsMessage message) {
        if (message.flavor() == Flavor.NBNS) {
            return switch (message.opcode()) {
                case 0 -> "Name query";
                case 5 -> "Registration";
                case 6 -> "Release";
                case 7 -> "Wait for acknowledgement";
                case 8 -> "Refresh";
                case 15 -> "Multi-homed registration";
                default -> "Operation " + message.opcode();
            };
        }
        return switch (message.opcode()) {
            case 0 -> "Standard query";
            case 1 -> "Inverse query";
            case 2 -> "Server status request";
            case 4 -> "Zone change notification";
            case 5 -> "Dynamic update";
            default -> "Operation " + message.opcode();
        };
    }

    private static String operation(DnsMessage message) {
        return operationName(message) + (message.response() ? " response" : "");
    }

    static String info(Frame frame, int layer) {
        DnsMessage message = message(frame, layer, true);
        if (!message.hasHeader()) {
            return frame.layerProtocol(layer).shortName() + ", incomplete header";
        }
        StringBuilder text = new StringBuilder(operation(message));
        if (message.flavor() != Flavor.NBNS) {
            text.append(' ').append(Layers.hex16(message.id()));
        }
        if (message.response() && message.replyCode() != 0) {
            text.append(' ').append(DnsMessage.replyCodeName(message.replyCode()));
        }
        int items = 0;
        for (Question question : message.questions()) {
            if (items++ == ITEMS_IN_INFO) {
                return text.append(" …").toString();
            }
            text.append(' ').append(message.typeName(question.type())).append(' ').append(question.name());
            if (message.flavor() == Flavor.MDNS) {
                text.append(question.unicastResponse() ? ", \"QU\" question" : ", \"QM\" question");
            }
        }
        for (ResourceRecord record : message.answers()) {
            if (items++ == ITEMS_IN_INFO) {
                return text.append(" …").toString();
            }
            text.append(' ').append(message.typeName(record.type())).append(' ');
            boolean named = record.type() == DnsMessage.TYPE_A || record.type() == DnsMessage.TYPE_AAAA
                    || !message.questions().isEmpty();
            text.append(named ? record.data() : record.name() + " " + record.data());
        }
        return text.toString();
    }
}
