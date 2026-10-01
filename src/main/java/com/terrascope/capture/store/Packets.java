package com.terrascope.capture.store;

import com.terrascope.capture.dissect.Address;
import com.terrascope.capture.dissect.AddressKind;
import com.terrascope.capture.dissect.Dissector;
import com.terrascope.capture.dissect.FieldKey;
import com.terrascope.capture.dissect.FieldValues;
import com.terrascope.capture.dissect.Frame;
import com.terrascope.capture.dissect.LayerState;
import com.terrascope.capture.dissect.Protocol;
import com.terrascope.capture.dissect.StreamView;
import com.terrascope.capture.dissect.TcpFinding;
import com.terrascope.capture.filter.DisplayFilter;
import com.terrascope.capture.filter.FilterSyntaxException;
import com.terrascope.model.capture.PacketDetail;
import com.terrascope.model.capture.PacketNote;
import com.terrascope.model.capture.PacketSummary;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.service.CaptureException;
import com.terrascope.service.PacketStore;
import com.terrascope.service.PacketView;
import com.terrascope.service.PacketViewListener;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * The packets of one session. Raw bytes live in a working file ({@link PacketLog}); what the packet
 * list, the display filter and the statistics need for every packet lives in memory in primitive
 * columns that grow in chunks of {@value #CHUNK} packets, about 60 bytes per packet.
 *
 * <p>One writer thread calls {@link #append}; it scans each packet once, follows its conversation
 * and fills the columns, then publishes the new size. Readers on any thread see every packet below
 * {@link #size()} completely. {@link #summary} builds a row from the columns and one decode of the
 * packet's bytes, and keeps the last few thousand rows; {@link #bytes} and {@link #detail} read and
 * decode on demand. After {@link #close()} every read fails with {@link IllegalStateException}.
 */
public final class Packets implements PacketStore, AutoCloseable {

    private static final int CHUNK_BITS = 14;
    static final int CHUNK = 1 << CHUNK_BITS;
    private static final int CHUNK_MASK = CHUNK - 1;
    private static final int SUMMARY_CACHE = 4096;

    private static final int NOTE_MASK = (1 << PacketNote.values().length) - 1;
    private static final int FLAGS_SHIFT = 11;
    private static final int FINDINGS_SHIFT = 20;
    private static final int HAS_PORTS = 1 << 28;
    private static final int SENT_BY_A = 1 << 29;
    private static final int FLAGS_KNOWN = 1 << 30;
    private static final int LENGTH_KNOWN = 1 << 31;
    private static final ProtocolKind[] KINDS = ProtocolKind.values();

    /** The columns of {@value #CHUNK} consecutive packets. */
    private static final class Chunk {
        final long[] offset = new long[CHUNK];
        final long[] time = new long[CHUNK];
        final int[] captured = new int[CHUNK];
        final int[] original = new int[CHUNK];
        final int[] source = new int[CHUNK];
        final int[] destination = new int[CHUNK];
        final int[] sourceMac = new int[CHUNK];
        final int[] destinationMac = new int[CHUNK];
        final int[] ports = new int[CHUNK];
        final int[] layers = new int[CHUNK];
        final int[] conversation = new int[CHUNK];
        final int[] bits = new int[CHUNK];
        final byte[] kind = new byte[CHUNK];
        final char[] payload = new char[CHUNK];
    }

    private record ConversationKey(boolean tcp, long lower, long upper) {
        static ConversationKey of(boolean tcp, int sourceId, int sourcePort, int destinationId, int destinationPort) {
            long source = (long) sourceId << 16 | sourcePort;
            long destination = (long) destinationId << 16 | destinationPort;
            return new ConversationKey(tcp, Math.min(source, destination), Math.max(source, destination));
        }
    }

    private final PacketLog log;
    private final int linkType;
    private final int capacity;
    private final AddressBook addresses = new AddressBook();
    private final Map<ConversationKey, Conversation> conversationIndex = new HashMap<>();
    private final Frame scratch = new Frame();
    private final AtomicReferenceArray<PacketSummary> summaries = new AtomicReferenceArray<>(SUMMARY_CACHE);
    private final List<FilteredView> views = new CopyOnWriteArrayList<>();
    private volatile Conversation[] conversations = new Conversation[64];
    private int conversationCount;
    private int tcpStreams;
    private int udpStreams;
    private volatile Chunk[] chunks = new Chunk[16];
    private volatile int size;
    private volatile long wireBytes;
    private volatile boolean closed;

    private Packets(PacketLog log, int linkType, int capacity) {
        this.log = log;
        this.linkType = linkType;
        this.capacity = capacity;
    }

    /**
     * Creates the store and its working file.
     *
     * @param workingFile must not exist yet; deleted when the store is closed
     * @param linkType    link type of every packet, e.g. {@link Dissector#LINK_ETHERNET}
     * @param capacity    the store takes no more packets than this
     */
    public static Packets create(Path workingFile, int linkType, int capacity) throws IOException {
        return new Packets(new PacketLog(workingFile), linkType, Math.max(1, capacity));
    }

    public int linkType() {
        return linkType;
    }

    public int capacity() {
        return capacity;
    }

    public Path workingFile() {
        return log.file();
    }

    /** Bytes the working file takes on disk. */
    public long workingFileBytes() {
        return log.reservedBytes();
    }

    @Override
    public int size() {
        return size;
    }

    /** Bytes on the wire of all stored packets. */
    public long wireBytes() {
        return wireBytes;
    }

    public boolean full() {
        return size >= capacity;
    }

    // Writing ------------------------------------------------------------------------------------

    /**
     * Stores packets and makes them visible. Writer thread only.
     *
     * @return how many were stored; fewer than given when the capacity is reached
     */
    public int append(List<RawPacket> batch) throws IOException {
        requireOpen();
        int index = size;
        long bytes = wireBytes;
        for (RawPacket packet : batch) {
            if (index >= capacity) {
                break;
            }
            store(index, packet);
            bytes += chunkOf(index).original[index & CHUNK_MASK];
            index++;
        }
        int stored = index - size;
        if (stored > 0) {
            wireBytes = bytes;
            size = index;
            for (FilteredView view : views) {
                view.wake();
            }
        }
        return stored;
    }

    private Chunk chunkOf(int index) {
        return chunks[index >>> CHUNK_BITS];
    }

    private Chunk writableChunk(int index) {
        int number = index >>> CHUNK_BITS;
        Chunk[] current = chunks;
        if (number < current.length && current[number] != null) {
            return current[number];
        }
        if (number >= current.length) {
            current = Arrays.copyOf(current, Math.max(current.length * 2, number + 1));
        }
        Chunk chunk = new Chunk();
        current[number] = chunk;
        chunks = current;
        return chunk;
    }

    private void store(int index, RawPacket packet) throws IOException {
        byte[] data = packet.data();
        int captured = data.length;
        long offset = log.append(data, captured);
        Frame frame = scratch;
        Dissector.scanHeaders(frame, data, captured, packet.originalLength(), linkType, null);
        int sourceId = addressId(frame.addressKind(), frame.sourceHigh(), frame.sourceLow());
        int destinationId = addressId(frame.addressKind(), frame.destinationHigh(), frame.destinationLow());

        int bits = 0;
        int findings = 0;
        Conversation conversation = null;
        if (frame.sourcePort() >= 0 && (frame.tcp() || frame.udp())) {
            bits |= HAS_PORTS;
            conversation = conversationOf(frame, sourceId, destinationId);
            boolean sentByA = conversation.addressA() == sourceId && conversation.portA() == frame.sourcePort();
            if (conversation.tcp() && tcpState(frame) == LayerState.COMPLETE) {
                if (conversation.sequence().restartedBy(sentByA, frame)) {
                    conversation = newConversation(frame, sourceId, destinationId);
                    sentByA = true;
                }
                findings = conversation.sequence().analyse(sentByA, frame, packet.timestampNanos());
            }
            if (sentByA) {
                bits |= SENT_BY_A;
            }
        }
        Dissector.scanPayload(frame, conversation != null && conversation.quic());
        if (conversation != null && frame.kind() == ProtocolKind.QUIC) {
            conversation.markQuic();
        }
        int notes = frame.notes();
        for (TcpFinding finding : TcpFinding.values()) {
            if ((findings & finding.bit()) != 0 && finding.note() != null) {
                notes |= 1 << finding.note().ordinal();
            }
        }
        int tcpLayer = frame.layerOf(Protocol.TCP);
        if (tcpLayer >= 0 && frame.layerLength(tcpLayer) >= 14) {
            bits |= FLAGS_KNOWN | frame.tcpFlags() << FLAGS_SHIFT;
        }
        if (tcpLayer >= 0 && frame.layerState(tcpLayer) == LayerState.COMPLETE) {
            bits |= LENGTH_KNOWN;
        }
        bits |= notes | findings << FINDINGS_SHIFT;

        Chunk chunk = writableChunk(index);
        int at = index & CHUNK_MASK;
        chunk.offset[at] = offset;
        chunk.time[at] = packet.timestampNanos();
        chunk.captured[at] = captured;
        chunk.original[at] = frame.originalLength();
        chunk.source[at] = sourceId;
        chunk.destination[at] = destinationId;
        chunk.sourceMac[at] = frame.hasMac() ? addresses.idOf(AddressKind.MAC, 0, frame.sourceMac()) : -1;
        chunk.destinationMac[at] = frame.hasMac() ? addresses.idOf(AddressKind.MAC, 0, frame.destinationMac()) : -1;
        chunk.ports[at] = (bits & HAS_PORTS) != 0 ? frame.sourcePort() << 16 | frame.destinationPort() : 0;
        chunk.layers[at] = frame.layerMask();
        chunk.conversation[at] = conversation == null ? -1 : conversation.id();
        chunk.bits[at] = bits;
        chunk.kind[at] = (byte) frame.kind().ordinal();
        chunk.payload[at] = (char) Math.min(frame.payloadLength(), Character.MAX_VALUE);
    }

    private int addressId(AddressKind kind, long high, long low) {
        return kind == AddressKind.NONE ? -1 : addresses.idOf(kind, high, low);
    }

    private static LayerState tcpState(Frame frame) {
        int layer = frame.layerOf(Protocol.TCP);
        return layer < 0 ? LayerState.CUT : frame.layerState(layer);
    }

    private Conversation conversationOf(Frame frame, int sourceId, int destinationId) {
        ConversationKey key = ConversationKey.of(frame.tcp(), sourceId, frame.sourcePort(), destinationId,
                frame.destinationPort());
        Conversation known = conversationIndex.get(key);
        return known != null ? known : newConversation(frame, sourceId, destinationId);
    }

    private Conversation newConversation(Frame frame, int sourceId, int destinationId) {
        boolean tcp = frame.tcp();
        Conversation conversation = new Conversation(conversationCount, tcp, tcp ? tcpStreams++ : udpStreams++,
                sourceId, frame.sourcePort(), destinationId, frame.destinationPort());
        Conversation[] current = conversations;
        if (conversationCount == current.length) {
            current = Arrays.copyOf(current, current.length * 2);
        }
        current[conversationCount++] = conversation;
        conversations = current;
        conversationIndex.put(ConversationKey.of(tcp, sourceId, frame.sourcePort(), destinationId,
                frame.destinationPort()), conversation);
        return conversation;
    }

    // Columns ------------------------------------------------------------------------------------

    private Chunk readable(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Packet " + index + " of " + size);
        }
        return chunks[index >>> CHUNK_BITS];
    }

    public long timestampNanos(int index) {
        return readable(index).time[index & CHUNK_MASK];
    }

    public int capturedLength(int index) {
        return readable(index).captured[index & CHUNK_MASK];
    }

    public int originalLength(int index) {
        return readable(index).original[index & CHUNK_MASK];
    }

    /** Address id of the source shown in the packet list, or -1. */
    public int source(int index) {
        return readable(index).source[index & CHUNK_MASK];
    }

    public int destination(int index) {
        return readable(index).destination[index & CHUNK_MASK];
    }

    /** -1 when the packet has no ports. */
    public int sourcePort(int index) {
        Chunk chunk = readable(index);
        int at = index & CHUNK_MASK;
        return (chunk.bits[at] & HAS_PORTS) != 0 ? chunk.ports[at] >>> 16 : -1;
    }

    public int destinationPort(int index) {
        Chunk chunk = readable(index);
        int at = index & CHUNK_MASK;
        return (chunk.bits[at] & HAS_PORTS) != 0 ? chunk.ports[at] & 0xffff : -1;
    }

    public ProtocolKind kind(int index) {
        return KINDS[readable(index).kind[index & CHUNK_MASK]];
    }

    public int layerMask(int index) {
        return readable(index).layers[index & CHUNK_MASK];
    }

    /** One bit per {@link PacketNote}, by ordinal. */
    public int notes(int index) {
        return readable(index).bits[index & CHUNK_MASK] & NOTE_MASK;
    }

    /** Bits of {@link TcpFinding}. */
    public int findings(int index) {
        return readable(index).bits[index & CHUNK_MASK] >>> FINDINGS_SHIFT & 0xff;
    }

    /** The conversation id of a TCP or UDP packet, or -1. */
    public int conversationId(int index) {
        return readable(index).conversation[index & CHUNK_MASK];
    }

    /** True when endpoint A of the packet's conversation sent it. */
    public boolean sentByA(int index) {
        return (readable(index).bits[index & CHUNK_MASK] & SENT_BY_A) != 0;
    }

    public Conversation conversation(int id) {
        return conversations[id];
    }

    public Address address(int id) {
        return addresses.address(id);
    }

    /** Canonical text of an address id; empty for -1. */
    public String addressText(int id) {
        return addresses.text(id);
    }

    // Reading ------------------------------------------------------------------------------------

    private void requireOpen() {
        if (closed) {
            throw new IllegalStateException("The capture session was closed");
        }
    }

    @Override
    public byte[] bytes(int index) {
        requireOpen();
        Chunk chunk = readable(index);
        int at = index & CHUNK_MASK;
        return log.read(chunk.offset[at], chunk.captured[at]);
    }

    /**
     * The packet scanned again from its bytes, exactly as when it was stored.
     *
     * @param fields receives the filter values found while scanning; may be null
     */
    public Frame frame(int index, FieldValues fields) {
        byte[] data = bytes(index);
        Frame frame = new Frame();
        Dissector.scanHeaders(frame, data, data.length, originalLength(index), linkType, fields);
        Dissector.scanPayload(frame, kind(index) == ProtocolKind.QUIC);
        return frame;
    }

    /** What the packet's conversation adds to its description. */
    public StreamView streamView(int index) {
        int id = conversationId(index);
        if (id < 0) {
            return StreamView.ALONE;
        }
        Conversation conversation = conversations[id];
        if (!conversation.tcp()) {
            return StreamView.numbered(conversation.stream());
        }
        return conversation.sequence().view(sentByA(index), conversation.stream(), findings(index));
    }

    @Override
    public PacketSummary summary(int index) {
        requireOpen();
        PacketSummary cached = summaries.get(index & (SUMMARY_CACHE - 1));
        if (cached != null && cached.number() == index + 1) {
            return cached;
        }
        PacketSummary summary = summary(index, frame(index, null));
        summaries.set(index & (SUMMARY_CACHE - 1), summary);
        return summary;
    }

    private PacketSummary summary(int index, Frame frame) {
        Set<PacketNote> notes = EnumSet.noneOf(PacketNote.class);
        int bits = notes(index);
        for (PacketNote note : PacketNote.values()) {
            if ((bits & 1 << note.ordinal()) != 0) {
                notes.add(note);
            }
        }
        return new PacketSummary(index + 1, timestampNanos(index), capturedLength(index), originalLength(index),
                addressText(source(index)), addressText(destination(index)), sourcePort(index),
                destinationPort(index), kind(index), Dissector.info(frame, streamView(index)), notes);
    }

    @Override
    public PacketDetail detail(int index) {
        requireOpen();
        Frame frame = frame(index, null);
        return new PacketDetail(summary(index, frame), Dissector.layers(frame, streamView(index)));
    }

    /**
     * The filter values kept in memory for a packet: frame numbers and lengths, addresses, ports,
     * TCP flags and length, stream numbers.
     */
    public void columnValues(int index, FieldValues values) {
        values.clear();
        Chunk chunk = readable(index);
        int at = index & CHUNK_MASK;
        values.number(FieldKey.FRAME_NUMBER, index + 1L);
        values.number(FieldKey.FRAME_LEN, chunk.original[at]);
        values.number(FieldKey.FRAME_CAP_LEN, chunk.captured[at]);
        if (chunk.sourceMac[at] >= 0) {
            values.address(FieldKey.ETH_SRC, 0, addresses.address(chunk.sourceMac[at]).low());
            values.address(FieldKey.ETH_DST, 0, addresses.address(chunk.destinationMac[at]).low());
        }
        addAddress(values, chunk.source[at], FieldKey.IP_SRC, FieldKey.IPV6_SRC);
        addAddress(values, chunk.destination[at], FieldKey.IP_DST, FieldKey.IPV6_DST);
        int bits = chunk.bits[at];
        boolean tcp = (chunk.layers[at] & Protocol.TCP.bit()) != 0;
        if ((bits & HAS_PORTS) != 0) {
            values.number(tcp ? FieldKey.TCP_SRCPORT : FieldKey.UDP_SRCPORT, chunk.ports[at] >>> 16);
            values.number(tcp ? FieldKey.TCP_DSTPORT : FieldKey.UDP_DSTPORT, chunk.ports[at] & 0xffff);
        }
        if ((bits & FLAGS_KNOWN) != 0) {
            int flags = bits >>> FLAGS_SHIFT;
            values.flag(FieldKey.TCP_FLAGS_SYN, (flags & Frame.TCP_SYN) != 0);
            values.flag(FieldKey.TCP_FLAGS_ACK, (flags & Frame.TCP_ACK) != 0);
            values.flag(FieldKey.TCP_FLAGS_FIN, (flags & Frame.TCP_FIN) != 0);
            values.flag(FieldKey.TCP_FLAGS_RESET, (flags & Frame.TCP_RST) != 0);
            values.flag(FieldKey.TCP_FLAGS_PUSH, (flags & Frame.TCP_PSH) != 0);
        }
        if ((bits & LENGTH_KNOWN) != 0) {
            values.number(FieldKey.TCP_LEN, chunk.payload[at]);
        }
        int id = chunk.conversation[at];
        if (id >= 0) {
            Conversation conversation = conversations[id];
            values.number(conversation.tcp() ? FieldKey.TCP_STREAM : FieldKey.UDP_STREAM, conversation.stream());
        }
    }

    private void addAddress(FieldValues values, int id, FieldKey ipv4, FieldKey ipv6) {
        if (id < 0) {
            return;
        }
        Address address = addresses.address(id);
        if (address.kind() == AddressKind.IPV4) {
            values.address(ipv4, 0, address.low());
        } else if (address.kind() == AddressKind.IPV6) {
            values.address(ipv6, address.high(), address.low());
        }
    }

    /** A reusable view of one packet at a time for the display filter; one per thread. */
    public PacketFields fields() {
        return new PacketFields(this);
    }

    // Views --------------------------------------------------------------------------------------

    @Override
    public PacketView view(String displayFilter, PacketViewListener listener) throws CaptureException {
        requireOpen();
        DisplayFilter filter;
        try {
            filter = DisplayFilter.compile(displayFilter);
        } catch (FilterSyntaxException e) {
            throw new CaptureException(CaptureException.Kind.INVALID_DISPLAY_FILTER, e.getMessage(),
                    "Correct the display filter; the list of fields shows what can be used.");
        }
        FilteredView view = new FilteredView(this, filter, listener);
        views.add(view);
        view.wake();
        return view;
    }

    void forget(FilteredView view) {
        views.remove(view);
    }

    public boolean closed() {
        return closed;
    }

    /** Closes the views, unmaps and deletes the working file. Idempotent. */
    @Override
    public void close() {
        closed = true;
        for (FilteredView view : views) {
            view.close();
        }
        log.close();
    }
}
