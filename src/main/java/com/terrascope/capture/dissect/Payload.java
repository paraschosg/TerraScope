package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketLayer;

/** The bytes no decoder claimed: undecoded data, and padding behind the end of the packet proper. */
final class Payload {

    private static final int PREVIEW = 32;

    private Payload() {
    }

    static PacketLayer describe(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        int length = frame.layerLength(layer);
        FieldList fields = new FieldList(bytes);
        boolean padding = frame.layerProtocol(layer) == Protocol.PADDING;
        String preview = bytes.hex(offset, Math.min(length, PREVIEW)) + (length > PREVIEW ? "…" : "");
        fields.add(padding ? "Padding" : "Data", preview, offset, length);
        return Layers.of(frame, layer, Layers.bytes(length), fields);
    }
}
