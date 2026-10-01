package com.terrascope.capture.npcap;

import com.terrascope.capture.CaptureDriver.LiveHandle;
import com.terrascope.capture.store.RawPacket;
import com.terrascope.service.CaptureException;
import com.terrascope.service.CaptureException.Kind;
import org.pcap4j.core.NotOpenException;
import org.pcap4j.core.PcapHandle;
import org.pcap4j.core.PcapNativeException;
import org.pcap4j.core.PcapStat;
import org.pcap4j.core.RawPacketListener;

import java.sql.Timestamp;
import java.util.function.Consumer;

/**
 * An open Npcap adapter. The loop thread only copies what pcap4j hands over into a
 * {@link RawPacket}; the timestamp and original length are per-thread values of pcap4j and are
 * read there. Stopping follows the order that works: {@link #breakLoop()}, join the loop thread,
 * {@link #dropped()}, {@link #close()}.
 */
final class NpcapLiveHandle implements LiveHandle {

    private final PcapHandle handle;
    private volatile boolean breaking;

    NpcapLiveHandle(PcapHandle handle) {
        this.handle = handle;
    }

    @Override
    public int linkType() {
        return handle.getDlt().value();
    }

    @Override
    public void loop(Consumer<RawPacket> sink) throws CaptureException {
        RawPacketListener listener = bytes -> {
            Timestamp time = handle.getTimestamp();
            long nanos = Math.floorDiv(time.getTime(), 1000L) * 1_000_000_000L + time.getNanos();
            Integer original = handle.getOriginalLength();
            sink.accept(new RawPacket(nanos, original == null ? bytes.length : original, bytes));
        };
        try {
            handle.loop(-1, listener);
        } catch (InterruptedException broken) {
            // breakLoop() ends the loop this way; it is the normal stop.
        } catch (PcapNativeException | NotOpenException | RuntimeException e) {
            if (breaking) {
                return;
            }
            throw new CaptureException(Kind.FAILED, "Capturing stopped: " + e.getMessage(),
                    "The adapter may have been disabled, unplugged or put to sleep. Start a new capture when it is "
                            + "back.", e);
        }
    }

    @Override
    public void breakLoop() {
        breaking = true;
        try {
            handle.breakLoop();
        } catch (NotOpenException ignored) {
            // Already closed: nothing loops any more.
        }
    }

    @Override
    public long dropped() {
        try {
            PcapStat stats = handle.getStats();
            return stats.getNumPacketsDropped() + stats.getNumPacketsDroppedByIf();
        } catch (PcapNativeException | NotOpenException | RuntimeException e) {
            return 0;
        }
    }

    @Override
    public void close() {
        handle.close();
    }
}
