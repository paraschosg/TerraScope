package com.terrascope.service;

import com.terrascope.model.capture.PacketSummary;

/**
 * The packets of a store that match a display filter, in capture order. Rows are only ever
 * appended. Matching runs in the background and follows the store as it grows. Thread-safe.
 * Close the view when the filter changes or the screen goes away.
 */
public interface PacketView extends AutoCloseable {

    /** The expression this view was created with; blank for "all packets". */
    String filter();

    /** Rows available now. */
    int size();

    /** 0-based index into the {@link PacketStore} of the packet shown in {@code row}. */
    int packetIndex(int row);

    /** Row that shows the packet with this store index, or -1 when it is filtered out (or not yet tested). */
    int rowOf(int packetIndex);

    PacketSummary summary(int row);

    /** True when every packet currently in the store has been tested. */
    boolean complete();

    @Override
    void close();
}
