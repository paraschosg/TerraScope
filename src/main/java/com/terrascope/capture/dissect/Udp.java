package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketLayer;

/** User Datagram Protocol. */
final class Udp {

    private static final int HEADER = 8;

    private Udp() {
    }

    static void scan(Frame frame, int offset, int end) {
        Octets bytes = frame.bytes;
        int present = end - offset;
        if (present >= 4) {
            frame.sourcePort = bytes.u16(offset);
            frame.destinationPort = bytes.u16(offset + 2);
        }
        if (present < HEADER) {
            frame.layer(Protocol.UDP, offset, present, LayerState.CUT);
            return;
        }
        int length = bytes.u16(offset + 4);
        boolean tooShort = length != 0 && length < HEADER;
        boolean tooLong = frame.transportLength >= 0 && length > frame.transportLength;
        if (tooShort || tooLong) {
            frame.layer(Protocol.UDP, offset, HEADER, LayerState.INVALID);
            return;
        }
        frame.layer(Protocol.UDP, offset, HEADER, LayerState.COMPLETE);
        int payloadEnd = length == 0 ? end : Math.min(end, offset + length);
        frame.payloadOffset = offset + HEADER;
        frame.payloadCaptured = payloadEnd - frame.payloadOffset;
        frame.payloadLength = length == 0 ? frame.payloadCaptured : length - HEADER;
    }

    static PacketLayer describe(Frame frame, int layer, StreamView stream) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        FieldList fields = new FieldList(bytes);
        int sourcePort = bytes.u16(offset);
        int destinationPort = bytes.u16(offset + 2);
        fields.number("Source port", WellKnown.port(sourcePort), offset, 2, FieldKey.UDP_SRCPORT, sourcePort);
        fields.number("Destination port", WellKnown.port(destinationPort), offset + 2, 2, FieldKey.UDP_DSTPORT,
                destinationPort);
        int length = bytes.u16(offset + 4);
        fields.add("Length", Integer.toString(length), offset + 4, 2);
        int checksum = bytes.u16(offset + 6);
        fields.add("Checksum", checksum == 0 ? "0x0000 (none)" : Layers.hex16(checksum) + " (not verified)",
                offset + 6, 2);
        if (stream.stream() >= 0) {
            fields.derived("Stream index", Integer.toString(stream.stream()), FieldKey.UDP_STREAM, stream.stream());
        }
        if (frame.layerState(layer) == LayerState.INVALID) {
            fields.derived("Problem", length < HEADER
                    ? "the length of " + Layers.bytes(length) + " is shorter than the header"
                    : "the length of " + Layers.bytes(length) + " exceeds the "
                            + Layers.bytes(frame.transportLength) + " the IP layer carries");
        }
        String summary = bytes.has(offset, 4) ? "Src Port: " + sourcePort + ", Dst Port: " + destinationPort : "";
        return Layers.of(frame, layer, summary, fields);
    }

    static String info(Frame frame, int layer) {
        if (frame.sourcePort < 0) {
            return "UDP, incomplete header";
        }
        String ports = frame.sourcePort + " → " + frame.destinationPort;
        return switch (frame.layerState(layer)) {
            case COMPLETE, CONTINUES -> ports + " Len=" + frame.payloadLength;
            case CUT -> ports + " [incomplete header]";
            case INVALID -> ports + " [bogus length " + frame.bytes.u16(frame.layerOffset(layer) + 4) + "]";
        };
    }
}
