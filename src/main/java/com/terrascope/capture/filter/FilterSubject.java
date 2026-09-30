package com.terrascope.capture.filter;

import com.terrascope.capture.dissect.FieldKey;
import com.terrascope.capture.dissect.FieldValues;

/** One packet as the display filter sees it. Not thread-safe; one per evaluating thread. */
public interface FilterSubject {

    /** One bit per protocol layer present, see {@code Protocol.bit()}. */
    int layerMask();

    /** One bit per {@code PacketNote}, by ordinal. */
    int notes();

    /**
     * The values of this packet that can hold {@code key} or one of its parts; other keys may be
     * present too. Values that need the packet decoded are only decoded when asked for.
     */
    FieldValues values(FieldKey key);
}
