package com.terrascope.demo;

import com.terrascope.model.capture.PacketSummary;
import com.terrascope.service.PacketView;
import com.terrascope.service.PacketViewListener;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The packets of a sample store that match a display filter. Matching runs as background work
 * of the sample time and follows the store as it grows; the listener hears about new rows at most
 * about 20 times per second and always once more when the view has caught up. Thread-safe.
 */
final class SamplePacketView implements PacketView {

    private static final Logger LOG = System.getLogger(SamplePacketView.class.getName());
    private static final long NOTIFY_EVERY_NANOS = 50_000_000L;

    private final SamplePacketStore store;
    private final DisplayFilter filter;
    private final PacketViewListener listener;
    private final SampleTime time;
    private final AtomicBoolean working = new AtomicBoolean();
    private final Object lock = new Object();
    private int[] rows = new int[256];
    private volatile int rowCount;
    private volatile int tested;
    private volatile boolean closed;
    private volatile boolean again;

    SamplePacketView(SamplePacketStore store, DisplayFilter filter, PacketViewListener listener, SampleTime time) {
        this.store = store;
        this.filter = filter;
        this.listener = listener;
        this.time = time;
    }

    /** The store has more packets; test them in the background. */
    void storeGrew() {
        if (closed) {
            return;
        }
        again = true;
        if (working.compareAndSet(false, true)) {
            time.background(this::catchUp);
        }
    }

    private void catchUp() {
        try {
            while (again && !closed) {
                again = false;
                long lastNotice = System.nanoTime();
                int total = store.size();
                boolean added = false;
                for (int index = tested; index < total && !closed; index++) {
                    boolean match = filter.everything() || filter.matches(store.packet(index));
                    synchronized (lock) {
                        if (match) {
                            if (rowCount == rows.length) {
                                rows = Arrays.copyOf(rows, rows.length * 2);
                            }
                            rows[rowCount] = index;
                            rowCount = rowCount + 1;
                            added = true;
                        }
                        tested = index + 1;
                    }
                    if (added && System.nanoTime() - lastNotice > NOTIFY_EVERY_NANOS) {
                        notifyListener(false);
                        lastNotice = System.nanoTime();
                        added = false;
                    }
                }
                if (!closed) {
                    notifyListener(complete());
                }
            }
        } finally {
            working.set(false);
            if (again && !closed && working.compareAndSet(false, true)) {
                time.background(this::catchUp);
            }
        }
    }

    private void notifyListener(boolean complete) {
        if (listener == null || closed) {
            return;
        }
        try {
            listener.onRows(rowCount, complete);
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Packet view listener failed", e);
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
        synchronized (lock) {
            if (row < 0 || row >= rowCount) {
                throw new IndexOutOfBoundsException("Row " + row + " of " + rowCount);
            }
            return rows[row];
        }
    }

    @Override
    public int rowOf(int packetIndex) {
        synchronized (lock) {
            int found = Arrays.binarySearch(rows, 0, rowCount, packetIndex);
            return found >= 0 ? found : -1;
        }
    }

    @Override
    public PacketSummary summary(int row) {
        return store.summary(packetIndex(row));
    }

    @Override
    public boolean complete() {
        return tested >= store.size();
    }

    @Override
    public void close() {
        closed = true;
        store.forget(this);
    }
}
