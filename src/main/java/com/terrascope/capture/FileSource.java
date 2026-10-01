package com.terrascope.capture;

import com.terrascope.capture.store.RawPacket;
import com.terrascope.service.CaptureException;

import java.io.IOException;
import java.util.List;

/** Packets read from a capture file on the session's worker thread. */
final class FileSource implements PacketSource {

    /** Reads one packet at a time; null at the end. */
    interface Records extends AutoCloseable {
        RawPacket next() throws IOException;

        @Override
        void close();
    }

    private final Records records;
    private final int linkType;
    private boolean exhausted;

    FileSource(Records records, int linkType) {
        this.records = records;
        this.linkType = linkType;
    }

    @Override
    public int linkType() {
        return linkType;
    }

    @Override
    public void start() {
    }

    @Override
    public int poll(List<RawPacket> batch, int max, long timeoutMillis) throws IOException {
        int added = 0;
        while (added < max && !exhausted) {
            RawPacket packet;
            try {
                packet = records.next();
            } catch (IOException e) {
                exhausted = true;
                throw e;
            }
            if (packet == null) {
                exhausted = true;
            } else {
                batch.add(packet);
                added++;
            }
        }
        return added;
    }

    @Override
    public boolean exhausted() {
        return exhausted;
    }

    @Override
    public CaptureException failure() {
        return null;
    }

    @Override
    public void stop() {
    }

    @Override
    public long droppedByDriver() {
        return 0;
    }

    @Override
    public long droppedBySource() {
        return 0;
    }

    @Override
    public void close() {
        records.close();
    }
}
