package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketLayer;

/** Builds {@link PacketLayer}s from what a scan recorded about a layer. */
final class Layers {

    private Layers() {
    }

    static PacketLayer of(Frame frame, int layer, String summary, FieldList fields) {
        return of(frame, layer, frame.layerProtocol(layer).title(), summary, fields);
    }

    static PacketLayer of(Frame frame, int layer, String title, String summary, FieldList fields) {
        LayerState state = frame.layerState(layer);
        if (state == LayerState.CUT) {
            fields.derived("Incomplete", frame.truncated()
                    ? "the capture length cut this layer short"
                    : "the packet ends inside this layer");
        } else if (state == LayerState.CONTINUES) {
            fields.derived("Continues", "the message goes on in a later TCP segment");
        }
        return new PacketLayer(title, summary, frame.layerOffset(layer), frame.layerLength(layer),
                frame.layerProtocol(layer).family(), state.malformed(), fields.list());
    }

    /** "1 byte" or "n bytes". */
    static String bytes(long count) {
        return count == 1 ? "1 byte" : count + " bytes";
    }

    static String hex16(int value) {
        return String.format("0x%04x", value);
    }

    static String hex8(int value) {
        return String.format("0x%02x", value);
    }
}
