package com.terrascope.capture.dissect;

/**
 * The sequence state of one TCP conversation. Every segment is compared with what was seen before
 * it, which finds retransmissions, duplicate acknowledgements, zero windows and gaps, following
 * the rules Wireshark uses so that the findings match what users know from there.
 *
 * <p>{@link #analyse} is called once per segment in capture order by the thread that stores
 * packets. The values {@link #view} reads are written before the segment they belong to becomes
 * visible in the store, and they never change afterwards.
 */
public final class TcpConversation {

    private static final long FAST_RETRANSMISSION_WINDOW = 20_000_000L;
    private static final long OUT_OF_ORDER_WINDOW = 3_000_000L;
    private static final int SHIFT_UNKNOWN = -1;
    private static final int SHIFT_NOT_OFFERED = -2;
    private static final int CONNECTION_FLAGS = Frame.TCP_SYN | Frame.TCP_FIN | Frame.TCP_RST;

    /** What one endpoint has sent so far. */
    private static final class Flow {
        private volatile boolean baseSet;
        private volatile int base;
        private boolean nextSet;
        private int next;
        private long nextTime;
        private boolean acknowledged;
        private int lastAcknowledgement;
        private long lastAcknowledgementTime;
        private boolean windowSet;
        private int window;
        private int duplicateAcknowledgements;
        private boolean lastWasKeepAlive;
        private volatile int windowShift = SHIFT_UNKNOWN;
    }

    private final Flow fromA = new Flow();
    private final Flow fromB = new Flow();

    /**
     * True when the segment opens a new connection between the same addresses and ports: a SYN
     * whose sequence number differs from the one this conversation started with.
     */
    public boolean restartedBy(boolean sentByA, Frame frame) {
        Flow forward = sentByA ? fromA : fromB;
        boolean opening = (frame.tcpFlags() & (Frame.TCP_SYN | Frame.TCP_ACK)) == Frame.TCP_SYN;
        return opening && forward.baseSet && forward.base != frame.tcpSequence();
    }

    /**
     * Compares a segment with the ones before it and remembers it.
     *
     * @param sentByA        direction of the segment
     * @param frame          the scanned segment; must have a complete TCP header
     * @param timestampNanos capture time of the segment
     * @return the findings as bits of {@link TcpFinding}
     */
    public int analyse(boolean sentByA, Frame frame, long timestampNanos) {
        Flow forward = sentByA ? fromA : fromB;
        Flow reverse = sentByA ? fromB : fromA;
        int flags = frame.tcpFlags();
        int sequence = frame.tcpSequence();
        int acknowledgement = frame.tcpAcknowledgement();
        int window = frame.tcpWindow();
        int length = frame.payloadLength();
        boolean synchronise = (flags & Frame.TCP_SYN) != 0;
        boolean finish = (flags & Frame.TCP_FIN) != 0;
        boolean acknowledges = (flags & Frame.TCP_ACK) != 0;
        boolean plain = (flags & CONNECTION_FLAGS) == 0;

        if (!forward.baseSet) {
            forward.base = synchronise ? sequence : sequence - 1;
            forward.baseSet = true;
        }
        if (!reverse.baseSet && acknowledges) {
            reverse.base = acknowledgement - 1;
            reverse.baseSet = true;
        }
        if (synchronise) {
            forward.windowShift = frame.tcpWindowShift() >= 0 ? frame.tcpWindowShift() : SHIFT_NOT_OFFERED;
        }

        int findings = 0;
        if (window == 0 && plain) {
            findings |= TcpFinding.ZERO_WINDOW.bit();
        }
        if (forward.nextSet && before(forward.next, sequence) && (flags & Frame.TCP_RST) == 0) {
            findings |= TcpFinding.PREVIOUS_SEGMENT_MISSING.bit();
        }
        boolean keepAlive = length <= 1 && plain && forward.nextSet && sequence == forward.next - 1;
        if (keepAlive) {
            findings |= TcpFinding.KEEP_ALIVE.bit();
        }
        boolean repeatsAcknowledgement = length == 0 && plain && acknowledges && window != 0
                && forward.windowSet && window == forward.window
                && forward.nextSet && sequence == forward.next
                && forward.acknowledged && acknowledgement == forward.lastAcknowledgement;
        boolean duplicateAcknowledgement = repeatsAcknowledgement && !reverse.lastWasKeepAlive;
        if (duplicateAcknowledgement) {
            forward.duplicateAcknowledgements++;
            findings |= TcpFinding.DUPLICATE_ACK.bit();
        } else {
            forward.duplicateAcknowledgements = 0;
        }
        if ((length > 0 || synchronise || finish) && !keepAlive) {
            findings |= repetition(forward, reverse, sequence, length, timestampNanos);
        }

        forward.window = window;
        forward.windowSet = true;
        if (acknowledges) {
            forward.lastAcknowledgement = acknowledgement;
            forward.lastAcknowledgementTime = timestampNanos;
            forward.acknowledged = true;
        }
        int behind = sequence + length + (synchronise ? 1 : 0) + (finish ? 1 : 0);
        if (!forward.nextSet || before(forward.next, behind)) {
            forward.next = behind;
            forward.nextTime = timestampNanos;
            forward.nextSet = true;
        }
        forward.lastWasKeepAlive = keepAlive;
        return findings;
    }

    /** Decides what a segment is that carries data the conversation has already seen or acknowledged. */
    private static int repetition(Flow forward, Flow reverse, int sequence, int length, long timestampNanos) {
        boolean notAdvanced = forward.nextSet && before(sequence, forward.next);
        if (notAdvanced && reverse.duplicateAcknowledgements >= 2 && reverse.lastAcknowledgement == sequence
                && timestampNanos - reverse.lastAcknowledgementTime < FAST_RETRANSMISSION_WINDOW) {
            return TcpFinding.FAST_RETRANSMISSION.bit();
        }
        if (notAdvanced && timestampNanos - forward.nextTime < OUT_OF_ORDER_WINDOW
                && forward.next != sequence + length) {
            return TcpFinding.OUT_OF_ORDER.bit();
        }
        if (length > 0 && reverse.acknowledged && !before(reverse.lastAcknowledgement, sequence + length)) {
            return TcpFinding.SPURIOUS_RETRANSMISSION.bit();
        }
        return notAdvanced ? TcpFinding.RETRANSMISSION.bit() : 0;
    }

    /** True when sequence number {@code a} lies before {@code b}, also across the 32-bit wrap. */
    private static boolean before(int a, int b) {
        return a - b < 0;
    }

    /**
     * What this conversation adds to the description of one of its segments.
     *
     * @param stream   number of the conversation among the TCP conversations of the capture
     * @param findings what {@link #analyse} returned for the segment
     */
    public StreamView view(boolean sentByA, int stream, int findings) {
        Flow forward = sentByA ? fromA : fromB;
        Flow reverse = sentByA ? fromB : fromA;
        return new StreamView(stream, forward.baseSet, forward.base, reverse.baseSet ? reverse.base : 0,
                windowShift(forward, reverse), findings);
    }

    /** The window only counts as scaled when both sides offered scaling in their SYN. */
    private static int windowShift(Flow forward, Flow reverse) {
        if (forward.windowShift == SHIFT_UNKNOWN || reverse.windowShift == SHIFT_UNKNOWN) {
            return -1;
        }
        boolean agreed = forward.windowShift >= 0 && reverse.windowShift >= 0;
        return agreed ? forward.windowShift : 0;
    }

    /** First sequence number of the direction, or 0 when none was seen. */
    public int base(boolean sentByA) {
        Flow flow = sentByA ? fromA : fromB;
        return flow.baseSet ? flow.base : 0;
    }
}
