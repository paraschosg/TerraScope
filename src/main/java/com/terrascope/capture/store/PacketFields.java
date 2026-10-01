package com.terrascope.capture.store;

import com.terrascope.capture.dissect.FieldKey;
import com.terrascope.capture.dissect.FieldValues;
import com.terrascope.capture.filter.FilterSubject;
import com.terrascope.capture.filter.Vocabulary;

/**
 * A stored packet as the display filter sees it. Values kept in memory are read from the columns;
 * the others are decoded from the packet's bytes, once per packet and only when the packet has a
 * layer that can carry them. Reused from packet to packet; not thread-safe.
 */
public final class PacketFields implements FilterSubject {

    private static final FieldValues NONE = new FieldValues();

    private final Packets packets;
    private final FieldValues columns = new FieldValues();
    private final FieldValues decoded = new FieldValues();
    private int index = -1;
    private int layerMask;
    private int notes;
    private boolean columnsRead;
    private boolean decodedRead;

    PacketFields(Packets packets) {
        this.packets = packets;
    }

    /** Points this object at another packet. */
    public PacketFields at(int packetIndex) {
        index = packetIndex;
        layerMask = packets.layerMask(packetIndex);
        notes = packets.notes(packetIndex);
        columnsRead = false;
        decodedRead = false;
        return this;
    }

    @Override
    public int layerMask() {
        return layerMask;
    }

    @Override
    public int notes() {
        return notes;
    }

    @Override
    public FieldValues values(FieldKey key) {
        int layers = Vocabulary.decodedLayers(key);
        if (layers == 0) {
            if (!columnsRead) {
                packets.columnValues(index, columns);
                columnsRead = true;
            }
            return columns;
        }
        if ((layerMask & layers) == 0) {
            return NONE;
        }
        if (!decodedRead) {
            packets.frame(index, decoded);
            decodedRead = true;
        }
        return decoded;
    }
}
