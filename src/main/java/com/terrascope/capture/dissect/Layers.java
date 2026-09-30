package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketField;
import com.terrascope.model.capture.PacketLayer;

import java.util.ArrayList;
import java.util.List;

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
        int offset = frame.layerOffset(layer);
        int end = offset + frame.layerLength(layer);
        return new PacketLayer(title, summary, offset, end - offset, frame.layerProtocol(layer).family(),
                state.malformed(), within(fields.list(), offset, end));
    }

    /**
     * The fields cut to the bytes of their layer: a header that announces more than the layer holds
     * (a broken length, bytes behind the end of the IP datagram) must not point outside it.
     */
    private static List<PacketField> within(List<PacketField> fields, int start, int end) {
        List<PacketField> kept = new ArrayList<>(fields.size());
        for (PacketField field : fields) {
            if (field.offset() < 0) {
                kept.add(field);
                continue;
            }
            int from = Math.max(field.offset(), start);
            int to = Math.min(field.offset() + field.length(), end);
            if (from >= to) {
                continue;
            }
            kept.add(new PacketField(field.name(), field.value(), from, to - from, field.filterKey(),
                    field.filterExpression(), within(field.children(), start, end)));
        }
        return kept;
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
