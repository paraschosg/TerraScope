package com.terrascope.demo;

import com.terrascope.model.capture.PacketDetail;
import com.terrascope.model.capture.PacketLayer;
import com.terrascope.model.capture.PacketNote;
import com.terrascope.model.capture.PacketSummary;
import com.terrascope.service.CaptureException;
import com.terrascope.service.PacketStore;
import com.terrascope.service.PacketView;
import com.terrascope.service.PacketViewListener;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The packets of one sample capture session: raw bytes plus the few facts each packet needs
 * (timestamp, original length, conversation, notes), and running statistics. Summaries and
 * details are decoded on demand; recent summaries are cached for table cells.
 *
 * <p>Thread-safe. One writer appends in capture order; any thread may read.
 */
final class SamplePacketStore implements PacketStore {

    private static final int SUMMARY_CACHE = 4_096;
    private static final int FROM_B = 1 << 30;

    private final SampleTime time;
    private final Object lock = new Object();
    private final StreamTracker tracker = new StreamTracker();
    private final TrafficStatistics statistics = new TrafficStatistics();
    private final List<SamplePacketView> views = new CopyOnWriteArrayList<>();
    private final Map<Integer, PacketSummary> summaries = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, PacketSummary> eldest) {
            return size() > SUMMARY_CACHE;
        }
    };
    private byte[][] frames = new byte[1_024][];
    private long[] timestamps = new long[1_024];
    private int[] originalLengths = new int[1_024];
    private int[] streamIds = new int[1_024];
    private int[] notes = new int[1_024];
    private volatile int size;
    private volatile boolean closed;

    SamplePacketStore(SampleTime time) {
        this.time = time;
    }

    /**
     * Adds packets in capture order and lets the views catch up. Returns the new size.
     */
    int append(List<PcapFiles.Packet> packets) {
        int newSize;
        synchronized (lock) {
            for (PcapFiles.Packet packet : packets) {
                ensureCapacity(size + 1);
                Dissection d = PacketDissector.dissect(packet.bytes(), packet.originalLength(), null, false);
                StreamTracker.Assignment assignment = tracker.track(d);
                StreamTracker.Stream stream = tracker.stream(assignment.streamId());
                statistics.add(packet.timestampNanos(), packet.originalLength(), d.kind, d.source(), d.destination(),
                        stream, assignment.fromA());
                int index = size;
                frames[index] = packet.bytes();
                timestamps[index] = packet.timestampNanos();
                originalLengths[index] = packet.originalLength();
                streamIds[index] = assignment.streamId();
                notes[index] = assignment.notes() | (assignment.fromA() ? 0 : FROM_B);
                size = index + 1;
            }
            newSize = size;
        }
        for (SamplePacketView view : views) {
            view.storeGrew();
        }
        return newSize;
    }

    @Override
    public int size() {
        return size;
    }

    @Override
    public PacketSummary summary(int index) {
        check(index);
        synchronized (summaries) {
            PacketSummary cached = summaries.get(index);
            if (cached != null) {
                return cached;
            }
        }
        Packet packet = packet(index);
        Dissection d = packet.facts();
        PacketSummary summary = new PacketSummary(index + 1, packet.timestamp, d.capturedLength, d.originalLength,
                d.source(), d.destination(), d.sourcePort, d.destinationPort, d.kind,
                PacketDissector.info(d, packet.context), noteSet(packet.notes));
        synchronized (summaries) {
            summaries.put(index, summary);
        }
        return summary;
    }

    @Override
    public byte[] bytes(int index) {
        check(index);
        synchronized (lock) {
            return frames[index].clone();
        }
    }

    @Override
    public PacketDetail detail(int index) {
        PacketSummary summary = summary(index);
        return new PacketDetail(summary, packet(index).layers());
    }

    @Override
    public PacketView view(String displayFilter, PacketViewListener listener) throws CaptureException {
        DisplayFilter filter;
        try {
            filter = DisplayFilter.parse(displayFilter);
        } catch (DisplayFilter.FilterException e) {
            throw new CaptureException(CaptureException.Kind.INVALID_DISPLAY_FILTER, e.getMessage(),
                    "Check the filter; the problem is at character " + (e.position + 1) + ".");
        }
        SamplePacketView view = new SamplePacketView(this, filter, listener, time);
        views.add(view);
        view.storeGrew();
        return view;
    }

    // For the session and its analysis ---------------------------------------------------------

    /** Everything a filter or a statistic needs about one packet. */
    Packet packet(int index) {
        check(index);
        synchronized (lock) {
            int packed = notes[index];
            boolean fromA = (packed & FROM_B) == 0;
            int streamId = streamIds[index];
            return new Packet(index, frames[index], originalLengths[index], timestamps[index], packed & ~FROM_B,
                    streamId, fromA, tracker.context(streamId, fromA), tracker.stream(streamId));
        }
    }

    long timestamp(int index) {
        check(index);
        return timestamps[index];
    }

    int originalLength(int index) {
        check(index);
        return originalLengths[index];
    }

    int streamId(int index) {
        check(index);
        return streamIds[index];
    }

    StreamTracker.Stream stream(int streamId) {
        synchronized (lock) {
            return tracker.stream(streamId);
        }
    }

    /** Reads the running statistics consistently with the packets present. */
    <T> T withStatistics(java.util.function.Function<TrafficStatistics, T> reader) {
        synchronized (lock) {
            return reader.apply(statistics);
        }
    }

    void forget(SamplePacketView view) {
        views.remove(view);
    }

    boolean closed() {
        return closed;
    }

    void close() {
        closed = true;
        for (SamplePacketView view : views) {
            view.close();
        }
        views.clear();
        synchronized (summaries) {
            summaries.clear();
        }
    }

    static Set<PacketNote> noteSet(int notes) {
        if (notes == 0) {
            return Set.of();
        }
        EnumSet<PacketNote> set = EnumSet.noneOf(PacketNote.class);
        for (PacketNote note : PacketNote.values()) {
            if (StreamTracker.has(notes, note)) {
                set.add(note);
            }
        }
        return set;
    }

    private void check(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Packet " + index + " of " + size);
        }
    }

    private void ensureCapacity(int wanted) {
        if (wanted <= frames.length) {
            return;
        }
        int capacity = Math.max(wanted, frames.length * 2);
        frames = Arrays.copyOf(frames, capacity);
        timestamps = Arrays.copyOf(timestamps, capacity);
        originalLengths = Arrays.copyOf(originalLengths, capacity);
        streamIds = Arrays.copyOf(streamIds, capacity);
        notes = Arrays.copyOf(notes, capacity);
    }

    /** One stored packet with what its conversation adds; decodes lazily. Not thread-safe. */
    static final class Packet implements DisplayFilter.Subject {
        final int index;
        final byte[] bytes;
        final int originalLength;
        final long timestamp;
        final int notes;
        final int streamId;
        final boolean fromA;
        final StreamContext context;
        final StreamTracker.Stream stream;
        private Dissection facts;
        private List<PacketLayer> layers;

        Packet(int index, byte[] bytes, int originalLength, long timestamp, int notes, int streamId, boolean fromA,
               StreamContext context, StreamTracker.Stream stream) {
            this.index = index;
            this.bytes = bytes;
            this.originalLength = originalLength;
            this.timestamp = timestamp;
            this.notes = notes;
            this.streamId = streamId;
            this.fromA = fromA;
            this.context = context;
            this.stream = stream;
        }

        @Override
        public Dissection facts() {
            if (facts == null) {
                facts = PacketDissector.dissect(bytes, originalLength, context, false);
            }
            return facts;
        }

        @Override
        public int number() {
            return index + 1;
        }

        @Override
        public int notes() {
            return notes;
        }

        @Override
        public StreamContext stream() {
            return context;
        }

        @Override
        public List<PacketLayer> layers() {
            if (layers == null) {
                Dissection detailed = PacketDissector.dissect(bytes, originalLength, context, true);
                layers = List.copyOf(detailed.layers);
                if (facts == null) {
                    facts = detailed;
                }
            }
            return layers;
        }
    }
}
