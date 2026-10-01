package com.terrascope.capture.dissect;

/**
 * What the conversation a TCP segment or UDP datagram belongs to adds to its description: the
 * number of the stream and, for TCP, the first sequence numbers, so that numbers can be shown
 * relative to them, the window scale agreed in the handshake, and the findings of the sequence
 * analysis.
 *
 * @param stream              number of the conversation among those of its transport, from 0;
 *                            -1 when the conversation is unknown
 * @param relative            false when sequence numbers are to be shown as sent
 * @param sequenceBase        sequence number that counts as zero for this segment's direction
 * @param acknowledgementBase sequence number that counts as zero for the other direction
 * @param windowShift         bits the window is shifted by, or -1 when the handshake was not seen
 * @param findings            bits of {@link TcpFinding}
 */
public record StreamView(int stream, boolean relative, int sequenceBase, int acknowledgementBase,
                         int windowShift, int findings) {

    /** A packet looked at on its own, without its conversation. */
    public static final StreamView ALONE = new StreamView(-1, false, 0, 0, -1, 0);

    /** A packet of a conversation that has a number but no sequence state, such as UDP. */
    public static StreamView numbered(int stream) {
        return new StreamView(stream, false, 0, 0, -1, 0);
    }

    /** The sequence number as shown: relative to the base, as an unsigned 32-bit value. */
    public long shownSequence(int sequence) {
        return (relative ? sequence - sequenceBase : sequence) & 0xffff_ffffL;
    }

    public long shownAcknowledgement(int acknowledgement) {
        return (relative ? acknowledgement - acknowledgementBase : acknowledgement) & 0xffff_ffffL;
    }

    /** The window in bytes: scaled when the scale is known, else as sent. */
    public long shownWindow(int window) {
        return windowShift > 0 ? (long) window << windowShift : window;
    }

    public boolean has(TcpFinding finding) {
        return (findings & finding.bit()) != 0;
    }
}
