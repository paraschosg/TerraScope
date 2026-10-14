package com.terrascope.service;

import com.terrascope.model.capture.PacketDetail;
import com.terrascope.model.capture.PacketSummary;

/**
 * The packets of a capture session, addressed by 0-based index. Only ever grows. Thread-safe.
 * {@link #summary} is cheap enough for table cells; {@link #detail} decodes on demand and belongs
 * off the JavaFX thread.
 */
public interface PacketStore {

    int size();

    PacketSummary summary(int index);

    /**
     * The packet's capture time in nanoseconds since the epoch, without building a summary
     * (which decodes the packet for its info text). Cheap enough for per-packet readers.
     */
    default long timestampNanos(int index) {
        return summary(index).timestampNanos();
    }

    /** The captured bytes. The caller owns the returned array. */
    byte[] bytes(int index);

    PacketDetail detail(int index);

    /**
     * Opens a filtered view.
     *
     * @param displayFilter expression; blank = all packets
     * @param listener      may be null
     * @throws CaptureException with kind INVALID_DISPLAY_FILTER
     */
    PacketView view(String displayFilter, PacketViewListener listener) throws CaptureException;
}
