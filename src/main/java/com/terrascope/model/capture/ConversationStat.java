package com.terrascope.model.capture;

/**
 * Traffic between two endpoints. A is the endpoint that sent the first packet seen.
 *
 * @param portA          -1 when the protocol has no ports
 * @param portB          -1 when the protocol has no ports
 * @param firstSeenNanos nanoseconds since the epoch, same base as {@link PacketSummary#timestampNanos()}
 * @param lastSeenNanos  nanoseconds since the epoch
 */
public record ConversationStat(
        String addressA,
        int portA,
        String addressB,
        int portB,
        ProtocolKind protocol,
        long packetsAToB,
        long packetsBToA,
        long bytesAToB,
        long bytesBToA,
        long firstSeenNanos,
        long lastSeenNanos) {

    public long packets() {
        return packetsAToB + packetsBToA;
    }

    public long bytes() {
        return bytesAToB + bytesBToA;
    }
}
