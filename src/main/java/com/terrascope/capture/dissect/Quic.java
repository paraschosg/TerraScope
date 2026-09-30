package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketLayer;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;

/**
 * QUIC, recognised by the long header that opens every connection. Nothing is decrypted: the
 * header fields that travel in the clear are shown, the rest is protected payload. Packets with
 * the short header carry no mark of their own and are only recognised in a conversation that was
 * seen opening.
 */
final class Quic {

    private static final int LONG_HEADER = 0x80;
    private static final int FIXED_BIT = 0x40;
    private static final long VERSION_NEGOTIATION = 0;
    private static final long VERSION_1 = 1;
    private static final long VERSION_2 = 0x6b3343cfL;
    private static final int LONGEST_CONNECTION_ID = 20;
    private static final int MAX_PACKETS = 8;

    private enum Kind {
        INITIAL("Initial"),
        ZERO_RTT("0-RTT"),
        HANDSHAKE("Handshake"),
        RETRY("Retry"),
        VERSION_NEGOTIATION("Version Negotiation"),
        PROTECTED("Protected Payload");

        private final String label;

        Kind(String label) {
            this.label = label;
        }
    }

    /**
     * One QUIC packet of a datagram.
     *
     * @param tokenLengthOffset position of the token length of an Initial packet, else -1
     * @param lengthOffset      position of the length field, or -1 when the packet has none
     */
    private record Packet(int offset, int length, Kind kind, long version, int destinationIdOffset,
                          int destinationIdLength, int sourceIdOffset, int sourceIdLength, int tokenLengthOffset,
                          int tokenOffset, int tokenLength, int lengthOffset, int bodyOffset) {
    }

    private Quic() {
    }

    /**
     * Records the datagram as QUIC.
     *
     * @param known true when the conversation was seen opening, which lets short headers count
     * @return false when the datagram is not recognisably QUIC
     */
    static boolean scan(Frame frame, int offset, int end, boolean known) {
        List<Packet> packets = packets(frame.bytes, offset, end, known);
        if (packets.isEmpty()) {
            return false;
        }
        frame.layer(Protocol.QUIC, offset, end - offset,
                frame.payloadCaptured < frame.payloadLength ? LayerState.CUT : LayerState.COMPLETE);
        return true;
    }

    private static boolean knownVersion(long version) {
        return version == VERSION_1 || version == VERSION_2 || version >>> 8 == 0xff0000L;
    }

    /** The packets of the datagram; empty when it does not start with a QUIC packet. */
    private static List<Packet> packets(Octets bytes, int offset, int end, boolean known) {
        List<Packet> packets = new ArrayList<>();
        int cursor = offset;
        while (cursor < end && packets.size() < MAX_PACKETS) {
            Packet packet = packet(bytes, cursor, end, known || !packets.isEmpty());
            if (packet == null) {
                break;
            }
            packets.add(packet);
            cursor += packet.length();
        }
        return packets;
    }

    private static Packet packet(Octets bytes, int offset, int end, boolean known) {
        int first = bytes.u8(offset);
        if ((first & LONG_HEADER) == 0) {
            return known && (first & FIXED_BIT) != 0
                    ? new Packet(offset, end - offset, Kind.PROTECTED, -1, -1, 0, -1, 0, -1, -1, 0, -1, offset + 1)
                    : null;
        }
        if (end - offset < 7) {
            return null;
        }
        long version = bytes.u32(offset + 1);
        int destinationIdLength = bytes.u8(offset + 5);
        int destinationId = offset + 6;
        int sourceIdLength = bytes.u8(destinationId + destinationIdLength);
        int sourceId = destinationId + destinationIdLength + 1;
        int cursor = sourceId + sourceIdLength;
        if (cursor > end) {
            return null;
        }
        if (version == VERSION_NEGOTIATION) {
            boolean versionList = end > cursor && (end - cursor) % 4 == 0;
            return versionList
                    ? new Packet(offset, end - offset, Kind.VERSION_NEGOTIATION, version, destinationId,
                            destinationIdLength, sourceId, sourceIdLength, -1, -1, 0, -1, cursor)
                    : null;
        }
        if (!knownVersion(version) || (first & FIXED_BIT) == 0 || destinationIdLength > LONGEST_CONNECTION_ID
                || sourceIdLength > LONGEST_CONNECTION_ID) {
            return null;
        }
        Kind kind = kind(version, first >>> 4 & 3);
        if (kind == Kind.RETRY) {
            return new Packet(offset, end - offset, kind, version, destinationId, destinationIdLength, sourceId,
                    sourceIdLength, -1, cursor, end - cursor, -1, end);
        }
        int tokenLengthOffset = -1;
        int tokenOffset = -1;
        int tokenLength = 0;
        if (kind == Kind.INITIAL) {
            long announced = variableInteger(bytes, cursor, end);
            if (announced < 0 || announced > end - cursor) {
                return null;
            }
            tokenLengthOffset = cursor;
            tokenOffset = cursor + variableLength(bytes, cursor);
            tokenLength = (int) announced;
            cursor = tokenOffset + tokenLength;
        }
        long bodyLength = variableInteger(bytes, cursor, end);
        if (bodyLength < 0) {
            return null;
        }
        int body = cursor + variableLength(bytes, cursor);
        int length = (int) Math.min(end - offset, body - offset + bodyLength);
        return new Packet(offset, length, kind, version, destinationId, destinationIdLength, sourceId,
                sourceIdLength, tokenLengthOffset, tokenOffset, tokenLength, cursor, body);
    }

    /** Version 2 numbers the packet types differently, to keep middleboxes from relying on them. */
    private static Kind kind(long version, int type) {
        int canonical = version == VERSION_2 ? type + 3 & 3 : type;
        return switch (canonical) {
            case 0 -> Kind.INITIAL;
            case 1 -> Kind.ZERO_RTT;
            case 2 -> Kind.HANDSHAKE;
            default -> Kind.RETRY;
        };
    }

    /** Bytes of the variable-length integer at {@code offset}: 1, 2, 4 or 8. */
    private static int variableLength(Octets bytes, int offset) {
        return 1 << (bytes.u8(offset) >>> 6);
    }

    /** The variable-length integer at {@code offset}, or -1 when it does not fit before {@code end}. */
    private static long variableInteger(Octets bytes, int offset, int end) {
        if (offset >= end) {
            return -1;
        }
        int length = variableLength(bytes, offset);
        if (end - offset < length) {
            return -1;
        }
        long value = bytes.u8(offset) & 0x3f;
        for (int i = 1; i < length; i++) {
            value = value << 8 | bytes.u8(offset + i);
        }
        return value;
    }

    private static List<Packet> packets(Frame frame, int layer) {
        int offset = frame.layerOffset(layer);
        return packets(frame.bytes, offset, offset + frame.layerLength(layer), true);
    }

    static PacketLayer describe(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        FieldList fields = new FieldList(bytes);
        for (Packet packet : packets(frame, layer)) {
            FieldList parts = new FieldList(bytes);
            int offset = packet.offset();
            parts.add("Header form", packet.kind() == Kind.PROTECTED ? "Short header" : "Long header", offset, 1);
            if (packet.kind() != Kind.PROTECTED) {
                parts.add("Packet type", packet.kind().label, offset, 1);
                parts.add("Version", versionName(packet.version()), offset + 1, 4);
                parts.add("Destination connection ID length", Integer.toString(packet.destinationIdLength()),
                        offset + 5, 1);
                parts.add("Destination connection ID",
                        bytes.hex(packet.destinationIdOffset(), packet.destinationIdLength()),
                        packet.destinationIdOffset(), packet.destinationIdLength());
                parts.add("Source connection ID length", Integer.toString(packet.sourceIdLength()),
                        packet.sourceIdOffset() - 1, 1);
                parts.add("Source connection ID", bytes.hex(packet.sourceIdOffset(), packet.sourceIdLength()),
                        packet.sourceIdOffset(), packet.sourceIdLength());
            }
            if (packet.tokenLengthOffset() >= 0) {
                parts.add("Token length", Integer.toString(packet.tokenLength()), packet.tokenLengthOffset(),
                        packet.tokenOffset() - packet.tokenLengthOffset());
            }
            if (packet.tokenOffset() >= 0) {
                parts.add(packet.kind() == Kind.RETRY ? "Retry token and integrity tag" : "Token",
                        Layers.bytes(packet.tokenLength()), packet.tokenOffset(), packet.tokenLength());
            }
            if (packet.lengthOffset() >= 0) {
                parts.add("Length", Long.toString(variableInteger(bytes, packet.lengthOffset(), bytes.limit())),
                        packet.lengthOffset(), packet.bodyOffset() - packet.lengthOffset());
            }
            int bodyLength = offset + packet.length() - packet.bodyOffset();
            parts.add(packet.kind() == Kind.VERSION_NEGOTIATION ? "Supported versions" : "Protected payload",
                    packet.kind() == Kind.VERSION_NEGOTIATION ? versions(bytes, packet.bodyOffset(), bodyLength)
                            : Layers.bytes(bodyLength),
                    packet.bodyOffset(), bodyLength);
            fields.group("QUIC packet", text(bytes, packet), offset, packet.length(), parts);
        }
        return Layers.of(frame, layer, info(frame, layer), fields);
    }

    private static String versions(Octets bytes, int offset, int length) {
        StringJoiner text = new StringJoiner(", ");
        for (int i = 0; i + 4 <= length; i += 4) {
            text.add(versionName(bytes.u32(offset + i)));
        }
        return text.toString();
    }

    private static String versionName(long version) {
        if (version == VERSION_1) {
            return "1";
        }
        if (version == VERSION_2) {
            return "2";
        }
        return version >>> 8 == 0xff0000L ? "draft-" + (version & 0xff) : String.format("0x%08x", version);
    }

    private static String text(Octets bytes, Packet packet) {
        StringBuilder text = new StringBuilder(packet.kind().label);
        if (packet.destinationIdLength() > 0) {
            text.append(", DCID=").append(bytes.hex(packet.destinationIdOffset(), packet.destinationIdLength()));
        }
        if (packet.sourceIdLength() > 0) {
            text.append(", SCID=").append(bytes.hex(packet.sourceIdOffset(), packet.sourceIdLength()));
        }
        return text.toString();
    }

    static String info(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        List<Packet> packets = packets(frame, layer);
        if (packets.isEmpty()) {
            return "QUIC";
        }
        StringBuilder text = new StringBuilder(text(bytes, packets.getFirst()));
        for (Packet packet : packets.subList(1, packets.size())) {
            text.append(", ").append(packet.kind().label);
        }
        return text.toString();
    }
}
