package com.terrascope.capture.store;

import com.terrascope.capture.dissect.Dissector;
import com.terrascope.model.capture.PacketSummary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static com.terrascope.capture.TestPackets.ACK;
import static com.terrascope.capture.TestPackets.PSH;
import static com.terrascope.capture.TestPackets.ascii;
import static com.terrascope.capture.TestPackets.ethernet4;
import static com.terrascope.capture.TestPackets.ipv4;
import static com.terrascope.capture.TestPackets.tcp;
import static com.terrascope.capture.TestPackets.udp;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A few hundred thousand synthetic packets: the heap the store keeps per packet and the time it
 * takes, asserted generously so that the test is stable; the numbers are printed. Run with
 * {@code -Dterrascope.store.packets=1000000} for the one-million figure.
 */
class StoreGrowthTest {

    private static final int PACKETS = Integer.getInteger("terrascope.store.packets", 300_000);

    @TempDir
    Path folder;

    @Test
    void manyPacketsFitWithFewBytesOfHeapEach() throws Exception {
        Random random = new Random(1);
        List<byte[]> templates = new ArrayList<>();
        for (int host = 0; host < 50; host++) {
            String a = "10.0." + host + ".1";
            String b = "192.168.1." + (host + 2);
            templates.add(ethernet4(ipv4(a, b, 6, tcp(40000 + host, 443, 1, 1, PSH | ACK, 65535,
                    ascii("x".repeat(60))))));
            templates.add(ethernet4(ipv4(b, a, 17, udp(53, 50000 + host, new byte[40]))));
        }
        long before = usedHeap();
        long start = System.nanoTime();
        Packets packets = Packets.create(folder.resolve("growth.packets"), Dissector.LINK_ETHERNET, PACKETS);
        List<RawPacket> batch = new ArrayList<>(1024);
        long time = 1_700_000_000_000_000_000L;
        for (int i = 0; i < PACKETS; i++) {
            byte[] bytes = templates.get(random.nextInt(templates.size()));
            batch.add(new RawPacket(time += 10_000, bytes.length, bytes));
            if (batch.size() == 1024) {
                packets.append(batch);
                batch.clear();
            }
        }
        packets.append(batch);
        double seconds = (System.nanoTime() - start) / 1e9;
        long after = usedHeap();
        double perPacket = (after - before) / (double) PACKETS;
        assertEquals(PACKETS, packets.size());

        long summaryStart = System.nanoTime();
        int rows = 20_000;
        for (int i = 0; i < rows; i++) {
            PacketSummary summary = packets.summary(random.nextInt(PACKETS));
            assertTrue(summary.number() > 0);
        }
        double summaryMicros = (System.nanoTime() - summaryStart) / 1e3 / rows;

        System.out.printf("store: %,d packets in %.2f s (%,.0f packets/s), %.1f heap bytes per packet, "
                        + "working file %,d bytes, %.1f µs per uncached summary%n", PACKETS, seconds,
                PACKETS / seconds, perPacket, packets.workingFileBytes(), summaryMicros);
        assertTrue(perPacket < 150, "heap per packet: " + perPacket);
        assertTrue(seconds < 60, "seconds: " + seconds);
        assertTrue(summaryMicros < 500, "µs per summary: " + summaryMicros);
        packets.close();
    }

    private static long usedHeap() throws InterruptedException {
        Runtime runtime = Runtime.getRuntime();
        long used = Long.MAX_VALUE;
        for (int i = 0; i < 4; i++) {
            System.gc();
            Thread.sleep(50);
            used = Math.min(used, runtime.totalMemory() - runtime.freeMemory());
        }
        return used;
    }
}
