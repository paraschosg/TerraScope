package com.terrascope.ui.capture;

import com.terrascope.model.capture.PacketSummary;
import com.terrascope.model.capture.ProtocolKind;
import javafx.collections.ListChangeListener;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThrottleAndRowsTest {

    /** A scheduler that remembers the runs and their delays; the test decides when they happen. */
    private static final class Manual implements Throttle.Scheduler {
        final List<Runnable> runs = new ArrayList<>();
        final List<Long> delays = new ArrayList<>();

        @Override
        public void after(long delayNanos, Runnable run) {
            delays.add(delayNanos);
            runs.add(run);
        }

        void runAll() {
            List<Runnable> now = new ArrayList<>(runs);
            runs.clear();
            now.forEach(Runnable::run);
        }
    }

    @Test
    void requestsFoldIntoOneRunPerInterval() {
        long[] clock = {1_000_000_000L};
        Manual scheduler = new Manual();
        AtomicInteger ran = new AtomicInteger();
        Throttle throttle = new Throttle(50_000_000L, ran::incrementAndGet, () -> clock[0], scheduler);

        throttle.request();
        throttle.request();
        throttle.request();
        assertEquals(1, scheduler.runs.size(), "pending requests fold");
        assertEquals(0L, scheduler.delays.getFirst(), "the first run is immediate");
        scheduler.runAll();
        assertEquals(1, ran.get());

        clock[0] += 10_000_000L;
        throttle.request();
        assertEquals(40_000_000L, scheduler.delays.getLast(), "the next waits for the rest of the interval");
        scheduler.runAll();
        assertEquals(2, ran.get());

        clock[0] += 200_000_000L;
        throttle.request();
        assertEquals(0L, scheduler.delays.getLast());
        throttle.close();
        scheduler.runAll();
        assertEquals(2, ran.get(), "nothing runs after close");
        throttle.request();
        assertTrue(scheduler.runs.isEmpty());
    }

    @Test
    void rowListIsACountThatOnlyGrows() {
        RowList rows = new RowList();
        List<String> changes = new ArrayList<>();
        rows.addListener((ListChangeListener<Integer>) c -> {
            while (c.next()) {
                changes.add(c.wasAdded() + " " + c.getFrom() + "-" + c.getTo());
            }
        });
        rows.grow(3);
        rows.grow(2);
        rows.grow(5);
        assertEquals(5, rows.size());
        assertEquals(4, rows.get(4));
        assertEquals(List.of("true 0-3", "true 3-5"), changes);
        assertThrows(IndexOutOfBoundsException.class, () -> rows.get(5));
    }

    @Test
    void summaryCacheAsksOncePerRowAndForgetsTheOldest() {
        AtomicInteger asked = new AtomicInteger();
        SummaryCache cache = new SummaryCache(row -> {
            asked.incrementAndGet();
            return new PacketSummary(row + 1, row, 60, 60, "a", "b", -1, -1, ProtocolKind.ARP, "", Set.of());
        }, 2);
        assertEquals(1, cache.get(0).number());
        assertEquals(1, cache.get(0).number());
        assertEquals(1, asked.get());
        cache.get(1);
        cache.get(0);
        cache.get(2);
        assertEquals(2, cache.cached());
        cache.get(0);
        assertEquals(3, asked.get(), "row 0 was used recently and stayed");
        cache.get(1);
        assertEquals(4, asked.get(), "row 1 was the eldest and left");
    }
}
