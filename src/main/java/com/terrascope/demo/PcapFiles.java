package com.terrascope.demo;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Classic pcap files: written little-endian with nanosecond timestamps (magic 0xa1b23c4d),
 * link type Ethernet; read in either byte order with micro- or nanosecond timestamps. Keeps the
 * original length of every packet. Stateless.
 */
final class PcapFiles {

    static final int MAGIC_NANOS = 0xA1B2_3C4D;
    static final int MAGIC_MICROS = 0xA1B2_C3D4;
    static final int LINKTYPE_ETHERNET = 1;
    static final int SNAP_LENGTH = 262_144;

    /** One packet as stored in a file. */
    record Packet(long timestampNanos, byte[] bytes, int originalLength) {
    }

    private PcapFiles() {
    }

    /** Writes the packets, replacing the file. */
    static void write(Path file, List<Packet> packets) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(file), 1 << 16)) {
            ByteBuffer header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
            header.putInt(MAGIC_NANOS).putShort((short) 2).putShort((short) 4).putInt(0).putInt(0)
                    .putInt(SNAP_LENGTH).putInt(LINKTYPE_ETHERNET);
            out.write(header.array());
            ByteBuffer record = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
            for (Packet packet : packets) {
                record.clear();
                record.putInt((int) Math.floorDiv(packet.timestampNanos(), 1_000_000_000L))
                        .putInt((int) Math.floorMod(packet.timestampNanos(), 1_000_000_000L))
                        .putInt(packet.bytes().length)
                        .putInt(packet.originalLength());
                out.write(record.array());
                out.write(packet.bytes());
            }
        }
    }

    /**
     * Reads a classic pcap file with Ethernet frames.
     *
     * @throws IOException when the file cannot be read or is not such a file
     */
    static List<Packet> read(Path file) throws IOException {
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file), 1 << 16)) {
            byte[] start = in.readNBytes(24);
            if (start.length < 24) {
                throw new IOException("The file is too short to be a capture file");
            }
            ByteBuffer header = ByteBuffer.wrap(start).order(ByteOrder.LITTLE_ENDIAN);
            int magic = header.getInt(0);
            ByteOrder order = ByteOrder.LITTLE_ENDIAN;
            if (magic != MAGIC_NANOS && magic != MAGIC_MICROS) {
                order = ByteOrder.BIG_ENDIAN;
                magic = ByteBuffer.wrap(start).order(order).getInt(0);
                if (magic != MAGIC_NANOS && magic != MAGIC_MICROS) {
                    throw new IOException("The file is not a classic pcap file");
                }
            }
            boolean nanos = magic == MAGIC_NANOS;
            int linkType = ByteBuffer.wrap(start).order(order).getInt(20);
            if (linkType != LINKTYPE_ETHERNET) {
                throw new IOException("Only Ethernet captures can be read (link type " + linkType + ")");
            }
            List<Packet> packets = new ArrayList<>();
            while (true) {
                byte[] recordHeader = in.readNBytes(16);
                if (recordHeader.length == 0) {
                    return packets;
                }
                if (recordHeader.length < 16) {
                    throw new EOFException("The file ends in the middle of a packet");
                }
                ByteBuffer record = ByteBuffer.wrap(recordHeader).order(order);
                long seconds = Integer.toUnsignedLong(record.getInt());
                long fraction = Integer.toUnsignedLong(record.getInt());
                int captured = record.getInt();
                int original = record.getInt();
                if (captured < 0 || captured > SNAP_LENGTH) {
                    throw new IOException("A packet in the file has an impossible length");
                }
                byte[] bytes = in.readNBytes(captured);
                if (bytes.length < captured) {
                    throw new EOFException("The file ends in the middle of a packet");
                }
                long timestamp = seconds * 1_000_000_000L + (nanos ? fraction : fraction * 1_000L);
                packets.add(new Packet(timestamp, bytes, Math.max(original, captured)));
            }
        }
    }
}
