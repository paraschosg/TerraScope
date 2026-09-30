package com.terrascope.demo;

/**
 * What the conversation a packet belongs to adds to its reading: relative sequence numbers, the
 * real window size and the length of QUIC connection ids.
 *
 * @param streamId          number of the TCP or UDP conversation within the capture
 * @param fromA             true when the packet was sent by the endpoint that spoke first
 * @param sequenceBase      initial sequence number of the sender; -1 when unknown
 * @param acknowledgedBase  initial sequence number of the receiver; -1 when unknown
 * @param windowShift       window scale the sender announced; -1 when the handshake was not seen
 * @param quicIdLength      length of the destination connection id in short QUIC headers; -1 when unknown
 */
record StreamContext(
        int streamId,
        boolean tcp,
        boolean fromA,
        long sequenceBase,
        long acknowledgedBase,
        int windowShift,
        int quicIdLength) {

    long relativeSequence(long sequence) {
        return sequenceBase < 0 ? sequence : (sequence - sequenceBase) & 0xFFFF_FFFFL;
    }

    long relativeAcknowledgement(long acknowledgement) {
        return acknowledgedBase < 0 ? acknowledgement : (acknowledgement - acknowledgedBase) & 0xFFFF_FFFFL;
    }

    long scaledWindow(int window) {
        return windowShift < 0 ? window : (long) window << windowShift;
    }
}
