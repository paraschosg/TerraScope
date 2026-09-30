package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketLayer;

/**
 * The line each side of an SSH connection sends first, e.g. "SSH-2.0-OpenSSH_9.6". The packets
 * that follow are binary and, after the key exchange, encrypted; they are not decoded.
 */
final class Ssh {

    private static final int PORT = 22;
    private static final int LONGEST_BANNER = 255;

    private Ssh() {
    }

    /**
     * Records the banner line at {@code offset}.
     *
     * @return false when the payload does not start with an SSH banner
     */
    static boolean scan(Frame frame, int offset, int end) {
        Octets bytes = frame.bytes;
        if (!bytes.startsWith(offset, "SSH-") || !Character.isDigit(bytes.u8(offset + 4))) {
            return false;
        }
        int lineFeed = bytes.indexOf('\n', offset, Math.min(end, offset + LONGEST_BANNER));
        if (lineFeed < 0) {
            frame.layer(Protocol.SSH, offset, end - offset, LayerState.CONTINUES);
        } else {
            frame.layer(Protocol.SSH, offset, lineFeed + 1 - offset, LayerState.COMPLETE);
        }
        return true;
    }

    /** The banner line without its line break. */
    private static String banner(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        int used = frame.layerLength(layer);
        while (used > 0 && (bytes.u8(offset + used - 1) == '\n' || bytes.u8(offset + used - 1) == '\r')) {
            used--;
        }
        return bytes.ascii(offset, used);
    }

    static PacketLayer describe(Frame frame, int layer) {
        FieldList fields = new FieldList(frame.bytes);
        String banner = banner(frame, layer);
        fields.add("Protocol", banner, frame.layerOffset(layer), frame.layerLength(layer));
        return Layers.of(frame, layer, banner, fields);
    }

    static String info(Frame frame, int layer) {
        String banner = banner(frame, layer);
        if (frame.sourcePort == PORT) {
            return "Server: Protocol (" + banner + ")";
        }
        return frame.destinationPort == PORT ? "Client: Protocol (" + banner + ")" : "Protocol (" + banner + ")";
    }
}
