package com.terrascope.capture.pcap;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Writes classic pcap: little-endian, nanosecond timestamps (magic {@code a1b23c4d}), original
 * lengths kept. Wireshark, tcpdump and {@link PcapReader} read it. Not thread-safe.
 */
public final class PcapWriter implements Closeable {

    private final OutputStream out;
    private final ByteBuffer recordHeader = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);

    /** Writes the file header to {@code out}; the writer owns and closes the stream. */
    public PcapWriter(OutputStream out, int linkType) throws IOException {
        this.out = new BufferedOutputStream(out, 1 << 16);
        ByteBuffer header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        header.putInt(PcapReader.MAGIC_NANOSECONDS).putShort((short) 2).putShort((short) 4).putInt(0).putInt(0)
                .putInt(PcapReader.LARGEST_RECORD).putInt(linkType);
        this.out.write(header.array());
    }

    /**
     * @param timestampNanos nanoseconds since the epoch; written as unsigned 32-bit seconds
     */
    public void write(long timestampNanos, int originalLength, byte[] data) throws IOException {
        recordHeader.clear();
        recordHeader.putInt((int) Math.floorDiv(timestampNanos, 1_000_000_000L))
                .putInt((int) Math.floorMod(timestampNanos, 1_000_000_000L))
                .putInt(data.length)
                .putInt(Math.max(originalLength, data.length));
        out.write(recordHeader.array());
        out.write(data);
    }

    @Override
    public void close() throws IOException {
        out.close();
    }
}
