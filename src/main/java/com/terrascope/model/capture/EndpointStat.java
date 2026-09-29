package com.terrascope.model.capture;

/** Traffic of one address. */
public record EndpointStat(
        String address,
        long packetsSent,
        long packetsReceived,
        long bytesSent,
        long bytesReceived) {

    public long packets() {
        return packetsSent + packetsReceived;
    }

    public long bytes() {
        return bytesSent + bytesReceived;
    }
}
