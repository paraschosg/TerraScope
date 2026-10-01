package com.terrascope.capture.store;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

/**
 * The captured bytes of a session in a working file, mapped into memory region by region.
 *
 * <p>One thread appends; any thread reads. A packet never straddles two regions. Reads copy from
 * the mapping, so they neither block the writer nor can an interrupted reader close the file for
 * everyone (as an interrupted {@code FileChannel} read would). The file is opened with
 * {@link StandardOpenOption#DELETE_ON_CLOSE}: Windows removes it when the last handle goes, also
 * when the process dies. After {@link #close()} every read fails with {@link IllegalStateException}.
 */
final class PacketLog implements AutoCloseable {

    /** Bytes per mapped region; the largest packet is far smaller. */
    static final long REGION = 16L << 20;

    private final Path file;
    private final FileChannel channel;
    private final Arena arena = Arena.ofShared();
    private volatile MemorySegment[] regions = new MemorySegment[4];
    private int regionCount;
    private long end;
    private boolean closed;

    PacketLog(Path file) throws IOException {
        this.file = file;
        this.channel = FileChannel.open(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.READ,
                StandardOpenOption.WRITE, StandardOpenOption.DELETE_ON_CLOSE);
    }

    Path file() {
        return file;
    }

    /**
     * Appends the first {@code length} bytes of {@code data}. Writer thread only; the bytes are
     * visible to readers once the caller has published the packet that refers to them.
     *
     * @return the offset to read the bytes from
     */
    long append(byte[] data, int length) throws IOException {
        if (length > REGION) {
            throw new IOException("A packet of " + length + " bytes is larger than a working-file region");
        }
        long inRegion = end % REGION;
        if (regionCount == 0 || inRegion + length > REGION) {
            end = (long) regionCount * REGION;
            inRegion = 0;
            mapRegion();
        }
        long offset = end;
        MemorySegment.copy(data, 0, regions[regionCount - 1], ValueLayout.JAVA_BYTE, inRegion, length);
        end += length;
        return offset;
    }

    private void mapRegion() throws IOException {
        MemorySegment region = channel.map(FileChannel.MapMode.READ_WRITE, (long) regionCount * REGION, REGION,
                arena);
        MemorySegment[] current = regions;
        if (regionCount == current.length) {
            current = Arrays.copyOf(current, current.length * 2);
        }
        current[regionCount] = region;
        regions = current;
        regionCount++;
    }

    /** A copy of {@code length} bytes at {@code offset}. */
    byte[] read(long offset, int length) {
        MemorySegment region = regions[(int) (offset / REGION)];
        byte[] bytes = new byte[length];
        MemorySegment.copy(region, ValueLayout.JAVA_BYTE, offset % REGION, bytes, 0, length);
        return bytes;
    }

    /** Bytes of the working file on disk, whole regions. */
    long reservedBytes() {
        return (long) regionCount * REGION;
    }

    /** Unmaps and deletes the working file. Idempotent. */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        arena.close();
        try {
            channel.close();
        } catch (IOException ignored) {
            // The file is deleted with its last handle; nothing else to release.
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // DELETE_ON_CLOSE removes it once Windows lets go of the mapping.
        }
    }
}
