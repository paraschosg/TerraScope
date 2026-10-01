package com.terrascope.capture;

import com.terrascope.capture.CaptureDriver.LiveHandle;
import com.terrascope.capture.store.RawPacket;
import com.terrascope.service.CaptureException;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Packets from an adapter. A capture thread runs the driver's loop and only enqueues; the queue is
 * bounded by count and by bytes, and what does not fit is counted as dropped instead of blocking
 * the driver. Stopping follows the order the driver needs: break the loop, join the capture
 * thread, read the driver's counters, close.
 */
final class LiveSource implements PacketSource {

    private static final Logger LOG = System.getLogger(LiveSource.class.getName());
    static final int QUEUE_PACKETS = 131_072;
    static final long QUEUE_BYTES = 128L << 20;
    private static final long JOIN_MILLIS = 5_000;

    private final LiveHandle handle;
    private final String threadName;
    private final ArrayBlockingQueue<RawPacket> queue = new ArrayBlockingQueue<>(QUEUE_PACKETS);
    private final AtomicLong queuedBytes = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();
    private Thread captureThread;
    private volatile boolean ended;
    private volatile CaptureException failure;
    private volatile long driverDropped;
    private boolean stopped;

    LiveSource(LiveHandle handle, String threadName) {
        this.handle = handle;
        this.threadName = threadName;
    }

    @Override
    public int linkType() {
        return handle.linkType();
    }

    @Override
    public void start() {
        captureThread = Thread.ofPlatform().name(threadName).daemon().start(() -> {
            try {
                handle.loop(this::enqueue);
            } catch (CaptureException e) {
                failure = e;
            } finally {
                ended = true;
            }
        });
    }

    private void enqueue(RawPacket packet) {
        long length = packet.data().length;
        if (queuedBytes.get() + length > QUEUE_BYTES || !queue.offer(packet)) {
            dropped.incrementAndGet();
            return;
        }
        queuedBytes.addAndGet(length);
    }

    @Override
    public int poll(List<RawPacket> batch, int max, long timeoutMillis) throws InterruptedException {
        RawPacket first = timeoutMillis > 0 ? queue.poll(timeoutMillis, TimeUnit.MILLISECONDS) : queue.poll();
        if (first == null) {
            return 0;
        }
        int before = batch.size();
        batch.add(first);
        queue.drainTo(batch, max - 1);
        long bytes = 0;
        for (int i = before; i < batch.size(); i++) {
            bytes += batch.get(i).data().length;
        }
        queuedBytes.addAndGet(-bytes);
        return batch.size() - before;
    }

    @Override
    public boolean exhausted() {
        return ended && queue.isEmpty();
    }

    @Override
    public CaptureException failure() {
        return failure;
    }

    @Override
    public synchronized void stop() {
        if (stopped) {
            return;
        }
        stopped = true;
        handle.breakLoop();
        if (captureThread != null) {
            try {
                captureThread.join(JOIN_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (captureThread.isAlive()) {
                LOG.log(Level.WARNING, "The capture thread did not end after the loop was broken");
            }
        }
        driverDropped = handle.dropped();
    }

    @Override
    public long droppedByDriver() {
        return stopped ? driverDropped : handle.dropped();
    }

    @Override
    public long droppedBySource() {
        return dropped.get();
    }

    @Override
    public synchronized void close() {
        stop();
        if (captureThread == null || !captureThread.isAlive()) {
            handle.close();
        }
        queue.clear();
    }
}
