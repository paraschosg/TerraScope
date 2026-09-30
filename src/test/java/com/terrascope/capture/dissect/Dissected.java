package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketField;
import com.terrascope.model.capture.PacketLayer;
import com.terrascope.model.capture.PacketNote;
import com.terrascope.model.capture.ProtocolKind;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * A packet run through the dissector, for assertions. Building one already checks what must hold
 * for every packet: the layers follow each other without gaps and cover the captured bytes, and
 * every field lies inside its layer.
 */
final class Dissected {

    final Frame frame = new Frame();
    final FieldValues values = new FieldValues();
    final List<PacketLayer> layers;
    final String info;

    private Dissected(byte[] packet, int originalLength, int linkType, StreamView stream) {
        Dissector.scan(frame, packet, packet.length, originalLength, linkType, values);
        layers = Dissector.layers(frame, stream);
        info = Dissector.info(frame, stream);
        assertTiles(packet.length);
    }

    static Dissected ethernet(byte[] packet) {
        return new Dissected(packet, packet.length, Dissector.LINK_ETHERNET, StreamView.ALONE);
    }

    static Dissected loopback(byte[] packet) {
        return new Dissected(packet, packet.length, Dissector.LINK_LOOPBACK, StreamView.ALONE);
    }

    /** A packet the capture length cut short: {@code originalLength} bytes were on the wire. */
    static Dissected truncated(byte[] packet, int originalLength) {
        return new Dissected(packet, originalLength, Dissector.LINK_ETHERNET, StreamView.ALONE);
    }

    static Dissected of(byte[] packet, int linkType, StreamView stream) {
        return new Dissected(packet, packet.length, linkType, stream);
    }

    private void assertTiles(int capturedLength) {
        int expected = 0;
        for (PacketLayer layer : layers) {
            assertEquals(expected, layer.offset(), "layer " + layer.name() + " must start where the one before ends");
            assertTrue(layer.length() > 0, "layer " + layer.name() + " must not be empty");
            for (PacketField field : layer.fields()) {
                assertInside(field, layer);
            }
            expected += layer.length();
        }
        assertEquals(capturedLength, expected, "the layers must cover the captured bytes");
    }

    private static void assertInside(PacketField field, PacketLayer layer) {
        if (field.offset() < 0) {
            assertEquals(0, field.length(), field.name() + " has no bytes and must have no length");
        } else {
            assertTrue(field.length() > 0, field.name() + " must have bytes");
            assertTrue(field.offset() >= layer.offset()
                            && field.offset() + field.length() <= layer.offset() + layer.length(),
                    field.name() + " must lie inside " + layer.name());
        }
        for (PacketField child : field.children()) {
            assertInside(child, layer);
        }
    }

    ProtocolKind kind() {
        return frame.kind();
    }

    Set<PacketNote> notes() {
        Set<PacketNote> notes = EnumSet.noneOf(PacketNote.class);
        for (PacketNote note : PacketNote.values()) {
            if ((frame.notes() & 1 << note.ordinal()) != 0) {
                notes.add(note);
            }
        }
        return notes;
    }

    List<String> layerNames() {
        return layers.stream().map(PacketLayer::name).toList();
    }

    PacketLayer layer(String name) {
        for (PacketLayer layer : layers) {
            if (layer.name().equals(name)) {
                return layer;
            }
        }
        return fail("no layer " + name + " in " + layerNames());
    }

    /** The first field with this name in the layer, searching parts of fields too. */
    PacketField field(String layerName, String fieldName) {
        for (PacketField field : allFields(layer(layerName))) {
            if (field.name().equals(fieldName)) {
                return field;
            }
        }
        return fail("no field " + fieldName + " in " + layerName);
    }

    String value(String layerName, String fieldName) {
        return field(layerName, fieldName).value();
    }

    boolean hasField(String layerName, String fieldName) {
        return allFields(layer(layerName)).stream().anyMatch(field -> field.name().equals(fieldName));
    }

    List<PacketField> allFields() {
        List<PacketField> all = new ArrayList<>();
        layers.forEach(layer -> all.addAll(allFields(layer)));
        return all;
    }

    private static List<PacketField> allFields(PacketLayer layer) {
        List<PacketField> all = new ArrayList<>();
        layer.fields().forEach(field -> collect(field, all));
        return all;
    }

    private static void collect(PacketField field, List<PacketField> all) {
        all.add(field);
        field.children().forEach(child -> collect(child, all));
    }

    /** The values the scan reported for a filter field, as text. */
    List<String> reported(FieldKey key) {
        List<String> found = new ArrayList<>();
        for (int i = 0; i < values.count(); i++) {
            if (values.key(i) == key) {
                found.add(switch (key.type()) {
                    case TEXT -> values.text(i);
                    case MAC -> Address.macText(values.low(i));
                    case IPV4 -> Address.ipv4Text(values.low(i));
                    case IPV6 -> Address.ipv6Text(values.high(i), values.low(i));
                    case NUMBER, FLAG -> Long.toString(values.low(i));
                });
            }
        }
        return found;
    }
}
