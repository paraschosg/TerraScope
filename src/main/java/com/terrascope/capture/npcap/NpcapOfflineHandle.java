package com.terrascope.capture.npcap;

import com.terrascope.capture.CaptureDriver.OfflineHandle;
import com.terrascope.capture.pcap.PcapFormatException;
import com.terrascope.capture.pcap.PcapReader;
import com.terrascope.capture.store.RawPacket;
import org.pcap4j.core.NotOpenException;
import org.pcap4j.core.PcapHandle;
import org.pcap4j.core.PcapNativeException;

import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.util.concurrent.TimeoutException;

/** A capture file read by Npcap's libpcap, which understands pcapng. */
final class NpcapOfflineHandle implements OfflineHandle {

    private final PcapHandle handle;
    private final Path copy;

    /** @param copy a temporary copy of the file to delete on close, or null */
    NpcapOfflineHandle(PcapHandle handle, Path copy) {
        this.handle = handle;
        this.copy = copy;
    }

    @Override
    public int linkType() {
        return handle.getDlt().value();
    }

    @Override
    public RawPacket next() throws IOException {
        try {
            byte[] bytes = handle.getNextRawPacketEx();
            if (bytes.length > PcapReader.LARGEST_RECORD) {
                throw new PcapFormatException("A packet of " + bytes.length + " bytes is larger than any capture "
                        + "keeps; the file is damaged");
            }
            Timestamp time = handle.getTimestamp();
            long nanos = Math.floorDiv(time.getTime(), 1000L) * 1_000_000_000L + time.getNanos();
            Integer original = handle.getOriginalLength();
            return new RawPacket(nanos, original == null ? bytes.length : Math.max(original, bytes.length), bytes);
        } catch (EOFException end) {
            return null;
        } catch (TimeoutException | NotOpenException e) {
            throw new IOException("The file could not be read", e);
        } catch (PcapNativeException e) {
            throw new PcapFormatException("The file is damaged: " + e.getMessage());
        }
    }

    @Override
    public void close() {
        handle.close();
        if (copy != null) {
            try {
                Files.deleteIfExists(copy);
            } catch (IOException ignored) {
                // A leftover in the working folder is removed at the next start.
            }
        }
    }
}
