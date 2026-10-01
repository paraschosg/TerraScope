package com.terrascope.capture.store;

import com.terrascope.capture.dissect.Dissector;
import com.terrascope.service.PacketView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.terrascope.capture.TestPackets.ACK;
import static com.terrascope.capture.TestPackets.tcpFromA;
import static com.terrascope.capture.TestPackets.udpFromA;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FilteredViewTest {

    @TempDir
    Path folder;

    private record Call(long nanos, int rows, boolean complete) {
    }

    /** Every third packet goes to port 443. */
    private static RawPacket packet(int i) {
        byte[] bytes = i % 3 == 0 ? tcpFromA(443, i, 1, ACK, new byte[0]) : udpFromA(5000, 6000, new byte[8]);
        return new RawPacket(i * 1000L, bytes.length, bytes);
    }

    @Test
    void viewFollowsAGrowingStoreFromAnotherThread() throws Exception {
        int total = 60_000;
        Packets packets = Packets.create(folder.resolve("grow.packets"), Dissector.LINK_ETHERNET, total);
        List<Call> calls = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        PacketView view = packets.view("tcp.port == 443", (rows, complete) -> {
            calls.add(new Call(System.nanoTime(), rows, complete));
            if (complete && rows == total / 3) {
                done.countDown();
            }
        });
        PacketView all = packets.view("", null);
        Thread writer = Thread.ofPlatform().start(() -> {
            List<RawPacket> batch = new ArrayList<>();
            for (int i = 0; i < total; i++) {
                batch.add(packet(i));
                if (batch.size() == 500) {
                    append(packets, batch);
                    batch.clear();
                    if (i % 5000 == 0) {
                        sleep();
                    }
                }
            }
            append(packets, batch);
        });
        writer.join();
        assertTrue(done.await(20, TimeUnit.SECONDS), "the view catches up; calls: " + calls.size());
        assertTrue(view.complete());
        assertEquals(total / 3, view.size());
        for (int row = 0; row < view.size(); row++) {
            int index = view.packetIndex(row);
            assertEquals(row * 3, index, "rows in capture order without gaps or repeats");
            assertEquals(row, view.rowOf(index));
        }
        assertEquals(-1, view.rowOf(1));
        assertEquals(-1, view.rowOf(total + 5));
        assertEquals(view.summary(5), packets.summary(15));
        for (int i = 1; i < calls.size(); i++) {
            assertTrue(calls.get(i).rows() >= calls.get(i - 1).rows(), "row counts never shrink");
            long gap = calls.get(i).nanos() - calls.get(i - 1).nanos();
            assertTrue(gap >= TimeUnit.MILLISECONDS.toNanos(45), "calls at most about 20 per second, gap " + gap);
        }
        assertTrue(waitFor(() -> all.complete() && all.size() == total));
        assertEquals(total - 1, all.packetIndex(total - 1));
        assertEquals(17, all.rowOf(17));

        int callsBefore = calls.size();
        view.close();
        append(packets, List.of(packet(0)));
        Thread.sleep(200);
        assertEquals(callsBefore, calls.size(), "no calls after close");
        packets.close();
        assertTrue(all.size() > 0);
    }

    @Test
    void closingTheStoreStopsMatchingQuietly() throws Exception {
        Packets packets = Packets.create(folder.resolve("close.packets"), Dissector.LINK_ETHERNET, 100_000);
        List<RawPacket> batch = new ArrayList<>();
        for (int i = 0; i < 100_000; i++) {
            batch.add(packet(i));
        }
        packets.append(batch);
        AtomicInteger calls = new AtomicInteger();
        PacketView view = packets.view("dns.qry.name contains \"x\" || tcp.port == 443", (rows, complete) ->
                calls.incrementAndGet());
        packets.close();
        int after = calls.get();
        Thread.sleep(200);
        assertEquals(after, calls.get());
        assertFalse(view.size() > 100_000 / 3);
        view.close();
    }

    private static void append(Packets packets, List<RawPacket> batch) {
        try {
            packets.append(batch);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static void sleep() {
        try {
            Thread.sleep(30);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean waitFor(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < end) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(10);
        }
        return false;
    }
}
