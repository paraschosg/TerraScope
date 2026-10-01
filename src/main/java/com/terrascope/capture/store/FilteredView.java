package com.terrascope.capture.store;

import com.terrascope.capture.filter.DisplayFilter;
import com.terrascope.core.Threads;
import com.terrascope.model.capture.PacketSummary;
import com.terrascope.service.PacketView;
import com.terrascope.service.PacketViewListener;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The packets of a store that match a display filter. Matching runs on the CPU pool in slices of
 * at most {@value #SLICE_MILLIS} ms, one slice at a time per view, and resumes whenever the store
 * grows. Rows are only appended and are published before the row count, so any thread can read
 * the rows below {@link #size()}. The listener is called at most every {@value #PAUSE_MILLIS} ms,
 * never concurrently, and never once {@link #close()} has returned.
 */
final class FilteredView implements PacketView {

    private static final Logger LOG = System.getLogger(FilteredView.class.getName());
    private static final int ROW_CHUNK_BITS = 14;
    private static final int ROW_CHUNK = 1 << ROW_CHUNK_BITS;
    private static final long SLICE_MILLIS = 20;
    private static final long PAUSE_MILLIS = 50;

    private final Packets packets;
    private final DisplayFilter filter;
    private final PacketViewListener listener;
    private final PacketFields fields;
    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicBoolean reminderPending = new AtomicBoolean();
    private final Object listenerLock = new Object();
    private volatile int[][] rows = new int[8][];
    private volatile int rowCount;
    private volatile int tested;
    private volatile boolean closed;
    private int notifiedRows = -1;
    private boolean notifiedComplete;
    private long lastNotified;

    FilteredView(Packets packets, DisplayFilter filter, PacketViewListener listener) {
        this.packets = packets;
        this.filter = filter;
        this.listener = listener;
        this.fields = packets.fields();
    }

    /** Resumes matching; called when the store grows. Any thread. */
    void wake() {
        if (!closed && running.compareAndSet(false, true)) {
            Threads.cpu().execute(this::run);
        }
    }

    private void run() {
        try {
            match();
            report();
        } catch (IllegalStateException | IndexOutOfBoundsException stopped) {
            if (!closed && !packets.closed()) {
                LOG.log(Level.WARNING, "Display filter matching stopped", stopped);
            }
            return;
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Display filter matching failed", e);
            return;
        } finally {
            running.set(false);
        }
        if (!closed && tested < packets.size()) {
            wake();
        }
    }

    private void match() {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(SLICE_MILLIS);
        int end = packets.size();
        int index = tested;
        if (filter.matchesAll()) {
            tested = end;
            rowCount = end;
            return;
        }
        while (index < end && !closed) {
            if (filter.matches(fields.at(index))) {
                append(index);
            }
            index++;
            if ((index & 255) == 0) {
                tested = index;
                if (System.nanoTime() > deadline) {
                    return;
                }
            }
        }
        tested = index;
    }

    private void append(int packetIndex) {
        int row = rowCount;
        int number = row >>> ROW_CHUNK_BITS;
        int[][] current = rows;
        if (number == current.length) {
            current = Arrays.copyOf(current, current.length * 2);
        }
        if (current[number] == null) {
            current[number] = new int[ROW_CHUNK];
        }
        current[number][row & (ROW_CHUNK - 1)] = packetIndex;
        rows = current;
        rowCount = row + 1;
    }

    /** Tells the listener about new rows or completion, or arranges to tell it after the pause. */
    private void report() {
        if (listener == null) {
            return;
        }
        int count = rowCount;
        boolean complete = complete();
        if (count == notifiedRows && (!complete || notifiedComplete)) {
            return;
        }
        long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - lastNotified);
        if (notifiedRows >= 0 && waited < PAUSE_MILLIS) {
            if (reminderPending.compareAndSet(false, true)) {
                Threads.timer().schedule(() -> {
                    reminderPending.set(false);
                    wake();
                }, PAUSE_MILLIS - waited, TimeUnit.MILLISECONDS);
            }
            return;
        }
        synchronized (listenerLock) {
            if (closed) {
                return;
            }
            notifiedRows = count;
            notifiedComplete = complete;
            lastNotified = System.nanoTime();
            try {
                listener.onRows(count, complete);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Packet view listener failed", e);
            }
        }
    }

    @Override
    public String filter() {
        return filter.text();
    }

    @Override
    public int size() {
        return rowCount;
    }

    @Override
    public int packetIndex(int row) {
        if (row < 0 || row >= rowCount) {
            throw new IndexOutOfBoundsException("Row " + row + " of " + rowCount);
        }
        if (filter.matchesAll()) {
            return row;
        }
        return rows[row >>> ROW_CHUNK_BITS][row & (ROW_CHUNK - 1)];
    }

    @Override
    public int rowOf(int packetIndex) {
        int count = rowCount;
        if (filter.matchesAll()) {
            return packetIndex >= 0 && packetIndex < count ? packetIndex : -1;
        }
        int[][] current = rows;
        int low = 0;
        int high = count - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            int value = current[middle >>> ROW_CHUNK_BITS][middle & (ROW_CHUNK - 1)];
            if (value < packetIndex) {
                low = middle + 1;
            } else if (value > packetIndex) {
                high = middle - 1;
            } else {
                return middle;
            }
        }
        return -1;
    }

    @Override
    public PacketSummary summary(int row) {
        return packets.summary(packetIndex(row));
    }

    @Override
    public boolean complete() {
        return tested >= packets.size();
    }

    @Override
    public void close() {
        synchronized (listenerLock) {
            closed = true;
        }
        packets.forget(this);
    }
}
