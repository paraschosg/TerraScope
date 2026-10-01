package com.terrascope.capture.pcap;

import com.terrascope.capture.store.RawPacket;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Reads classic pcap files (libpcap format 2.4): microsecond and nanosecond timestamps, both byte
 * orders, any link type, original lengths kept. Record lengths are checked before anything is
 * allocated, so a corrupt or hostile file cannot make the reader allocate more than
 * {@value #LARGEST_RECORD} bytes per packet. Not thread-safe.
 */
public final class PcapReader implements Closeable {

    public static final int MAGIC_MICROSECONDS = 0xa1b2c3d4;
    public static final int MAGIC_NANOSECONDS = 0xa1b23c4d;
    /** First four bytes of a pcapng file (its section header block type). */
    public static final int MAGIC_PCAPNG = 0x0a0d0d0a;
    /** Largest record accepted: the largest snapshot length libpcap uses. */
    public static final int LARGEST_RECORD = 262_144;
    private static final int FILE_HEADER = 24;
    private static final int RECORD_HEADER = 16;

    private final InputStream in;
    private final ByteOrder order;
    private final boolean nanoseconds;
    private final int snapLength;
    private final int linkType;
    private final byte[] recordHeader = new byte[RECORD_HEADER];
    private long records;
    private boolean cutShort;

    private PcapReader(InputStream in, ByteOrder order, boolean nanoseconds, int snapLength, int linkType) {
        this.in = in;
        this.order = order;
        this.nanoseconds = nanoseconds;
        this.snapLength = snapLength;
        this.linkType = linkType;
    }

    /** What the first bytes of a file say it is. */
    public enum Format { PCAP, PCAPNG, UNKNOWN, EMPTY }

    public static Format formatOf(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            byte[] head = in.readNBytes(4);
            if (head.length == 0) {
                return Format.EMPTY;
            }
            if (head.length < 4) {
                return Format.UNKNOWN;
            }
            int big = ByteBuffer.wrap(head).order(ByteOrder.BIG_ENDIAN).getInt();
            int little = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).getInt();
            if (big == MAGIC_PCAPNG) {
                return Format.PCAPNG;
            }
            boolean pcap = big == MAGIC_MICROSECONDS || big == MAGIC_NANOSECONDS
                    || little == MAGIC_MICROSECONDS || little == MAGIC_NANOSECONDS;
            return pcap ? Format.PCAP : Format.UNKNOWN;
        }
    }

    /**
     * Opens a classic pcap file and reads its header.
     *
     * @throws PcapFormatException when the file is not a classic pcap file
     */
    public static PcapReader open(Path file) throws IOException {
        InputStream in = new BufferedInputStream(Files.newInputStream(file), 1 << 16);
        try {
            byte[] header = in.readNBytes(FILE_HEADER);
            if (header.length == 0) {
                throw new PcapFormatException("The file is empty");
            }
            if (header.length < FILE_HEADER) {
                throw new PcapFormatException("The file is too short to be a capture file");
            }
            int big = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN).getInt(0);
            int little = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).getInt(0);
            ByteOrder order;
            boolean nanoseconds;
            if (little == MAGIC_MICROSECONDS || little == MAGIC_NANOSECONDS) {
                order = ByteOrder.LITTLE_ENDIAN;
                nanoseconds = little == MAGIC_NANOSECONDS;
            } else if (big == MAGIC_MICROSECONDS || big == MAGIC_NANOSECONDS) {
                order = ByteOrder.BIG_ENDIAN;
                nanoseconds = big == MAGIC_NANOSECONDS;
            } else if (big == MAGIC_PCAPNG) {
                throw new PcapFormatException("The file is in the pcapng format, not classic pcap");
            } else {
                throw new PcapFormatException("The file is not a pcap capture file");
            }
            ByteBuffer fields = ByteBuffer.wrap(header).order(order);
            int snapLength = fields.getInt(16);
            int linkType = fields.getInt(20) & 0x0fff_ffff;
            return new PcapReader(in, order, nanoseconds, snapLength, linkType);
        } catch (IOException | RuntimeException e) {
            in.close();
            throw e;
        }
    }

    public int linkType() {
        return linkType;
    }

    public boolean nanoseconds() {
        return nanoseconds;
    }

    public ByteOrder byteOrder() {
        return order;
    }

    /** The snapshot length the header states; informative only, never used to allocate. */
    public int snapLength() {
        return snapLength;
    }

    /** True when the file ended inside a record, e.g. because it was still being written. */
    public boolean cutShort() {
        return cutShort;
    }

    /**
     * The next packet, or null at the end of the file. A record cut off by the end of the file
     * also ends it; {@link #cutShort()} then says so.
     *
     * @throws PcapFormatException when a record states an impossible length
     */
    public RawPacket next() throws IOException {
        int read = in.readNBytes(recordHeader, 0, RECORD_HEADER);
        if (read == 0) {
            return null;
        }
        if (read < RECORD_HEADER) {
            cutShort = true;
            return null;
        }
        ByteBuffer fields = ByteBuffer.wrap(recordHeader).order(order);
        long seconds = fields.getInt(0) & 0xffff_ffffL;
        long fraction = fields.getInt(4) & 0xffff_ffffL;
        long captured = fields.getInt(8) & 0xffff_ffffL;
        long original = fields.getInt(12) & 0xffff_ffffL;
        if (captured > LARGEST_RECORD) {
            throw new PcapFormatException("Packet " + (records + 1) + " claims " + captured
                    + " captured bytes; the file is damaged");
        }
        byte[] data = new byte[(int) captured];
        if (in.readNBytes(data, 0, data.length) < data.length) {
            cutShort = true;
            return null;
        }
        records++;
        long nanos = seconds * 1_000_000_000L + (nanoseconds ? fraction : fraction * 1_000L);
        int originalLength = (int) Math.min(Integer.MAX_VALUE, Math.max(original, captured));
        return new RawPacket(nanos, originalLength, data);
    }

    @Override
    public void close() throws IOException {
        in.close();
    }
}
