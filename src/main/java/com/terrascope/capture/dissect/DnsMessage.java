package com.terrascope.capture.dissect;

import java.util.ArrayList;
import java.util.List;

/**
 * A message in the DNS wire format, which DNS, mDNS, LLMNR and NBNS share. Parsing stops at the
 * first entry that does not fit or is broken; what was read up to there stays available.
 */
final class DnsMessage {

    enum Flavor { DNS, MDNS, LLMNR, NBNS }

    /**
     * @param unicastResponse mDNS: the asker would like the answer sent to it alone ("QU")
     */
    record Question(int offset, int length, int nameLength, String name, int type, int recordClass,
                    boolean unicastResponse) {
    }

    /**
     * @param data the record's content as text, e.g. an address or a name
     */
    record ResourceRecord(int offset, int length, int nameLength, String name, int type, int recordClass,
                          long timeToLive, int dataOffset, int dataLength, String data) {
    }

    static final int HEADER = 12;
    static final int TYPE_A = 1;
    static final int TYPE_AAAA = 28;
    static final int TYPE_OPT = 41;
    private static final int TYPE_NB = 32;
    private static final int TYPE_NBSTAT = 33;
    private static final int MAX_NAME = 255;
    private static final int MAX_JUMPS = 16;
    private static final int NETBIOS_LABEL = 32;

    private final Octets bytes;
    private final int offset;
    private final int end;
    private final Flavor flavor;
    private final List<Question> questions = new ArrayList<>();
    private final List<ResourceRecord> answers = new ArrayList<>();
    private final List<ResourceRecord> authorities = new ArrayList<>();
    private final List<ResourceRecord> additionals = new ArrayList<>();
    private boolean complete;
    private int parsedEnd;

    private DnsMessage(Octets bytes, int offset, int end, Flavor flavor) {
        this.bytes = bytes;
        this.offset = offset;
        this.end = end;
        this.flavor = flavor;
    }

    /**
     * Parses the message in {@code [offset, end)}.
     *
     * @param records false to read only the header and the questions and merely step over the
     *                records, which is all the packet list needs
     */
    static DnsMessage parse(Octets bytes, int offset, int end, Flavor flavor, boolean records) {
        DnsMessage message = new DnsMessage(bytes, offset, Math.min(end, bytes.limit()), flavor);
        message.read(records);
        return message;
    }

    private void read(boolean records) {
        parsedEnd = Math.min(end, offset + HEADER);
        if (end - offset < HEADER) {
            return;
        }
        int cursor = offset + HEADER;
        for (int i = 0; i < count(0); i++) {
            StringBuilder name = new StringBuilder();
            int behindName = readName(cursor, name);
            if (behindName < 0 || end - behindName < 4) {
                return;
            }
            int recordClass = bytes.u16(behindName + 2);
            boolean multicast = flavor == Flavor.MDNS;
            questions.add(new Question(cursor, behindName + 4 - cursor, behindName - cursor, shown(name),
                    bytes.u16(behindName), multicast ? recordClass & 0x7fff : recordClass,
                    multicast && (recordClass & 0x8000) != 0));
            cursor = behindName + 4;
            parsedEnd = cursor;
        }
        List<List<ResourceRecord>> sections = List.of(answers, authorities, additionals);
        for (int section = 0; section < 3; section++) {
            for (int i = 0; i < count(section + 1); i++) {
                StringBuilder name = records ? new StringBuilder() : null;
                int behindName = readName(cursor, name);
                if (behindName < 0 || end - behindName < 10) {
                    return;
                }
                int dataLength = bytes.u16(behindName + 8);
                int dataOffset = behindName + 10;
                if (end - dataOffset < dataLength) {
                    return;
                }
                if (records) {
                    int type = bytes.u16(behindName);
                    sections.get(section).add(new ResourceRecord(cursor, dataOffset + dataLength - cursor,
                            behindName - cursor, shown(name), type, bytes.u16(behindName + 2),
                            bytes.u32(behindName + 4), dataOffset, dataLength, data(type, dataOffset, dataLength)));
                }
                cursor = dataOffset + dataLength;
                parsedEnd = cursor;
            }
        }
        complete = true;
    }

    private static String shown(StringBuilder name) {
        return name.isEmpty() ? "<Root>" : name.toString();
    }

    /**
     * Reads the name at {@code position}, following compression pointers.
     *
     * @param text receives the name; may be null
     * @return the position behind the name in the message, or -1 when the name is broken or cut
     */
    private int readName(int position, StringBuilder text) {
        int cursor = position;
        int behind = -1;
        int jumps = 0;
        int length = 0;
        while (cursor < end) {
            int label = bytes.u8(cursor);
            if (label == 0) {
                return behind < 0 ? cursor + 1 : behind;
            }
            if ((label & 0xc0) == 0xc0) {
                if (end - cursor < 2 || ++jumps > MAX_JUMPS) {
                    return -1;
                }
                if (behind < 0) {
                    behind = cursor + 2;
                }
                cursor = offset + (bytes.u16(cursor) & 0x3fff);
                continue;
            }
            if ((label & 0xc0) != 0 || end - cursor - 1 < label) {
                return -1;
            }
            length += label + 1;
            if (length > MAX_NAME) {
                return -1;
            }
            if (text != null) {
                if (!text.isEmpty()) {
                    text.append('.');
                }
                boolean netbios = flavor == Flavor.NBNS && label == NETBIOS_LABEL && text.isEmpty();
                text.append(netbios ? netbiosName(cursor + 1) : bytes.utf8(cursor + 1, label));
            }
            cursor += 1 + label;
        }
        return -1;
    }

    /** Decodes a first-level encoded NetBIOS name: 15 characters and a type, e.g. "WORKGROUP<1d>". */
    private String netbiosName(int position) {
        StringBuilder name = new StringBuilder(20);
        int suffix = 0;
        for (int i = 0; i < 16; i++) {
            int value = (bytes.u8(position + 2 * i) - 'A' & 0x0f) << 4 | bytes.u8(position + 2 * i + 1) - 'A' & 0x0f;
            if (i == 15) {
                suffix = value;
            } else {
                name.append(value >= 0x20 && value < 0x7f ? (char) value : '.');
            }
        }
        return name.toString().stripTrailing() + String.format("<%02x>", suffix);
    }

    private String data(int type, int dataOffset, int dataLength) {
        if (flavor == Flavor.NBNS) {
            if (type == TYPE_NB && dataLength >= 6) {
                return Address.ipv4Text(bytes.u32(dataOffset + 2));
            }
            return Layers.bytes(dataLength);
        }
        switch (type) {
            case TYPE_A:
                if (dataLength == 4) {
                    return Address.ipv4Text(bytes.u32(dataOffset));
                }
                break;
            case TYPE_AAAA:
                if (dataLength == 16) {
                    return Address.ipv6Text(bytes.i64(dataOffset), bytes.i64(dataOffset + 8));
                }
                break;
            case 2, 5, 6, 12, 39:
                return nameAt(dataOffset);
            case 15:
                if (dataLength > 2) {
                    return bytes.u16(dataOffset) + " " + nameAt(dataOffset + 2);
                }
                break;
            case 16:
                return texts(dataOffset, dataLength);
            case 33:
                if (dataLength > 6) {
                    return bytes.u16(dataOffset) + " " + bytes.u16(dataOffset + 2) + " " + bytes.u16(dataOffset + 4)
                            + " " + nameAt(dataOffset + 6);
                }
                break;
            case 64, 65:
                if (dataLength > 2) {
                    return bytes.u16(dataOffset) + " " + nameAt(dataOffset + 2);
                }
                break;
            default:
                break;
        }
        return Layers.bytes(dataLength);
    }

    private String nameAt(int position) {
        StringBuilder name = new StringBuilder();
        return readName(position, name) < 0 ? "<broken name>" : shown(name);
    }

    private String texts(int dataOffset, int dataLength) {
        StringBuilder text = new StringBuilder();
        int cursor = dataOffset;
        int dataEnd = dataOffset + dataLength;
        while (cursor < dataEnd) {
            int length = Math.min(bytes.u8(cursor), dataEnd - cursor - 1);
            if (!text.isEmpty()) {
                text.append(' ');
            }
            text.append('"').append(bytes.utf8(cursor + 1, length)).append('"');
            cursor += 1 + length;
        }
        return text.toString();
    }

    /** First byte of the message within the packet. */
    int offset() {
        return offset;
    }

    /** True when the twelve header bytes are there. */
    boolean hasHeader() {
        return end - offset >= HEADER;
    }

    /** True when every entry the header announces was read. */
    boolean complete() {
        return complete;
    }

    /** Position behind the last entry that was read. */
    int parsedEnd() {
        return parsedEnd;
    }

    Flavor flavor() {
        return flavor;
    }

    int id() {
        return bytes.u16(offset);
    }

    int flags() {
        return bytes.u16(offset + 2);
    }

    boolean response() {
        return (flags() & 0x8000) != 0;
    }

    int opcode() {
        return flags() >>> 11 & 0x0f;
    }

    int replyCode() {
        return flags() & 0x0f;
    }

    /** Entries announced for section 0 (questions) to 3 (additional records). */
    int count(int section) {
        return bytes.u16(offset + 4 + 2 * section);
    }

    List<Question> questions() {
        return questions;
    }

    List<ResourceRecord> answers() {
        return answers;
    }

    List<ResourceRecord> authorities() {
        return authorities;
    }

    List<ResourceRecord> additionals() {
        return additionals;
    }

    String typeName(int type) {
        if (flavor == Flavor.NBNS) {
            return switch (type) {
                case TYPE_NB -> "NB";
                case TYPE_NBSTAT -> "NBSTAT";
                default -> "type " + type;
            };
        }
        return switch (type) {
            case TYPE_A -> "A";
            case 2 -> "NS";
            case 5 -> "CNAME";
            case 6 -> "SOA";
            case 12 -> "PTR";
            case 13 -> "HINFO";
            case 15 -> "MX";
            case 16 -> "TXT";
            case TYPE_AAAA -> "AAAA";
            case 33 -> "SRV";
            case 35 -> "NAPTR";
            case 39 -> "DNAME";
            case TYPE_OPT -> "OPT";
            case 43 -> "DS";
            case 46 -> "RRSIG";
            case 47 -> "NSEC";
            case 48 -> "DNSKEY";
            case 64 -> "SVCB";
            case 65 -> "HTTPS";
            case 252 -> "AXFR";
            case 255 -> "ANY";
            default -> "type " + type;
        };
    }

    static String className(int recordClass) {
        return switch (recordClass) {
            case 1 -> "IN";
            case 3 -> "CH";
            case 4 -> "HS";
            case 254 -> "NONE";
            case 255 -> "ANY";
            default -> "class " + recordClass;
        };
    }

    static String replyCodeName(int code) {
        return switch (code) {
            case 0 -> "No error";
            case 1 -> "Format error";
            case 2 -> "Server failure";
            case 3 -> "No such name";
            case 4 -> "Not implemented";
            case 5 -> "Refused";
            case 6 -> "Name exists";
            case 7 -> "RRset exists";
            case 8 -> "RRset does not exist";
            case 9 -> "Not authoritative";
            case 10 -> "Name not in zone";
            default -> "Reply code " + code;
        };
    }
}
