package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketNote;
import com.terrascope.model.capture.ProtocolKind;

/**
 * What a scan learned about one packet: its layers and the facts the packet list, the filter and
 * the statistics need. A frame is a scratch object that is filled again for every packet; it is
 * not thread-safe and must not be kept.
 */
public final class Frame {

    /** Ethernet, two VLAN tags, IPv6, four extension headers, transport, application, data, padding. */
    public static final int MAX_LAYERS = 12;

    public static final int TCP_FIN = 0x01;
    public static final int TCP_SYN = 0x02;
    public static final int TCP_RST = 0x04;
    public static final int TCP_PSH = 0x08;
    public static final int TCP_ACK = 0x10;
    public static final int TCP_URG = 0x20;

    Octets bytes;
    int capturedLength;
    int originalLength;
    int linkType;
    FieldValues fields;

    int layerCount;
    final Protocol[] layerProtocols = new Protocol[MAX_LAYERS];
    final int[] layerOffsets = new int[MAX_LAYERS];
    final int[] layerLengths = new int[MAX_LAYERS];
    final LayerState[] layerStates = new LayerState[MAX_LAYERS];

    boolean hasMac;
    long sourceMac;
    long destinationMac;

    AddressKind addressKind;
    long sourceHigh;
    long sourceLow;
    long destinationHigh;
    long destinationLow;
    int ipProtocol;
    int hopLimit;
    boolean fragment;
    int transportLength;
    int trailerOffset;

    int sourcePort;
    int destinationPort;
    int tcpFlags;
    int tcpSequence;
    int tcpAcknowledgement;
    int tcpWindow;
    int tcpWindowShift;
    int payloadOffset;
    int payloadCaptured;
    int payloadLength;

    ProtocolKind kind;
    int layerMask;
    int notes;

    void reset(byte[] data, int capturedLength, int originalLength, int linkType, FieldValues fields) {
        this.bytes = new Octets(data, capturedLength);
        this.capturedLength = bytes.limit();
        this.originalLength = Math.max(originalLength, this.capturedLength);
        this.linkType = linkType;
        this.fields = fields;
        if (fields != null) {
            fields.clear();
        }
        layerCount = 0;
        hasMac = false;
        sourceMac = 0;
        destinationMac = 0;
        addressKind = AddressKind.NONE;
        sourceHigh = 0;
        sourceLow = 0;
        destinationHigh = 0;
        destinationLow = 0;
        ipProtocol = -1;
        hopLimit = -1;
        fragment = false;
        transportLength = -1;
        trailerOffset = this.capturedLength;
        sourcePort = -1;
        destinationPort = -1;
        tcpFlags = 0;
        tcpSequence = 0;
        tcpAcknowledgement = 0;
        tcpWindow = 0;
        tcpWindowShift = -1;
        payloadOffset = -1;
        payloadCaptured = 0;
        payloadLength = 0;
        kind = ProtocolKind.OTHER;
        layerMask = 0;
        notes = this.capturedLength < this.originalLength ? bit(PacketNote.TRUNCATED) : 0;
    }

    /** Appends a layer; when the table is full the last layer swallows the bytes instead. */
    void layer(Protocol protocol, int offset, int length, LayerState state) {
        if (length <= 0) {
            return;
        }
        if (layerCount == MAX_LAYERS) {
            int last = MAX_LAYERS - 1;
            layerLengths[last] = offset + length - layerOffsets[last];
            return;
        }
        layerProtocols[layerCount] = protocol;
        layerOffsets[layerCount] = offset;
        layerLengths[layerCount] = length;
        layerStates[layerCount] = state;
        layerCount++;
        if (protocol != Protocol.PADDING) {
            layerMask |= protocol.bit();
        }
        if (protocol.kind() != null) {
            kind = protocol.kind();
        }
        if (state == LayerState.INVALID || state == LayerState.CUT && !truncated()) {
            notes |= bit(PacketNote.MALFORMED);
        }
    }

    void note(PacketNote note) {
        notes |= bit(note);
    }

    static int bit(PacketNote note) {
        return 1 << note.ordinal();
    }

    public Octets bytes() {
        return bytes;
    }

    public int capturedLength() {
        return capturedLength;
    }

    public int originalLength() {
        return originalLength;
    }

    /** True when the capture length cut the packet short. */
    public boolean truncated() {
        return capturedLength < originalLength;
    }

    public int linkType() {
        return linkType;
    }

    public int layerCount() {
        return layerCount;
    }

    public Protocol layerProtocol(int layer) {
        return layerProtocols[layer];
    }

    public int layerOffset(int layer) {
        return layerOffsets[layer];
    }

    public int layerLength(int layer) {
        return layerLengths[layer];
    }

    public LayerState layerState(int layer) {
        return layerStates[layer];
    }

    /** Index of the first layer of this protocol, or -1. */
    public int layerOf(Protocol protocol) {
        for (int i = 0; i < layerCount; i++) {
            if (layerProtocols[i] == protocol) {
                return i;
            }
        }
        return -1;
    }

    public boolean has(Protocol protocol) {
        return (layerMask & protocol.bit()) != 0;
    }

    public boolean hasMac() {
        return hasMac;
    }

    public long sourceMac() {
        return sourceMac;
    }

    public long destinationMac() {
        return destinationMac;
    }

    /** Kind of the addresses the packet list shows: IP when there is an IP layer, else MAC. */
    public AddressKind addressKind() {
        return addressKind;
    }

    public long sourceHigh() {
        return sourceHigh;
    }

    public long sourceLow() {
        return sourceLow;
    }

    public long destinationHigh() {
        return destinationHigh;
    }

    public long destinationLow() {
        return destinationLow;
    }

    /** IP protocol number of the transport, or -1 when the packet is not IP. */
    public int ipProtocol() {
        return ipProtocol;
    }

    /** True for an IP fragment, whose transport layer is not decoded. */
    public boolean fragment() {
        return fragment;
    }

    /** -1 when the packet has no ports. */
    public int sourcePort() {
        return sourcePort;
    }

    /** -1 when the packet has no ports. */
    public int destinationPort() {
        return destinationPort;
    }

    public boolean tcp() {
        return has(Protocol.TCP);
    }

    public boolean udp() {
        return has(Protocol.UDP);
    }

    /** The low nine bits of the TCP flags field; zero when the packet is not TCP. */
    public int tcpFlags() {
        return tcpFlags;
    }

    public int tcpSequence() {
        return tcpSequence;
    }

    public int tcpAcknowledgement() {
        return tcpAcknowledgement;
    }

    /** The window as sent, before scaling. */
    public int tcpWindow() {
        return tcpWindow;
    }

    /** The window scale option of a SYN segment, or -1 when the segment carries none. */
    public int tcpWindowShift() {
        return tcpWindowShift;
    }

    /** First byte of the TCP or UDP payload within the captured bytes, or -1. */
    public int payloadOffset() {
        return payloadOffset;
    }

    /** Bytes of the payload that were captured. */
    public int payloadCaptured() {
        return payloadCaptured;
    }

    /** Bytes of TCP or UDP payload on the wire, as the headers state it. */
    public int payloadLength() {
        return payloadLength;
    }

    /** The highest protocol recognised. */
    public ProtocolKind kind() {
        return kind;
    }

    /** One bit per {@link Protocol} present, see {@link Protocol#bit()}. */
    public int layerMask() {
        return layerMask;
    }

    /** One bit per {@link PacketNote}, by ordinal. */
    public int notes() {
        return notes;
    }
}
