package com.terrascope.capture;

import com.terrascope.capture.dissect.Dissector;
import com.terrascope.capture.store.Packets;
import com.terrascope.capture.store.RawPacket;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Stores filled with hand-built packets for tests. */
public final class TestStores {

    /** Timestamp of the first packet: 2026-01-01T00:00:00Z. */
    public static final long START = 1_767_225_600_000_000_000L;
    /** Packets of {@link #ethernet(Path, List)} are this far apart. */
    public static final long SPACING = 1_000_000L;

    private TestStores() {
    }

    /** Ethernet packets one millisecond apart. */
    public static Packets ethernet(Path folder, List<byte[]> packets) {
        return of(folder, Dissector.LINK_ETHERNET, packets);
    }

    public static Packets of(Path folder, int linkType, List<byte[]> packets) {
        List<RawPacket> raw = new ArrayList<>();
        for (int i = 0; i < packets.size(); i++) {
            raw.add(new RawPacket(START + i * SPACING, packets.get(i).length, packets.get(i)));
        }
        return raw(folder, linkType, raw);
    }

    public static Packets raw(Path folder, int linkType, List<RawPacket> packets) {
        try {
            Packets store = Packets.create(folder.resolve(UUID.randomUUID() + ".packets"), linkType, 10_000_000);
            store.append(packets);
            return store;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
