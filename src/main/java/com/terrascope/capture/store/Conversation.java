package com.terrascope.capture.store;

import com.terrascope.capture.dissect.TcpConversation;

/**
 * A TCP connection or a UDP exchange between two address and port pairs. Endpoint A sent the first
 * packet seen. Numbered by the store in order of appearance: {@link #id()} across both transports,
 * {@link #stream()} within its transport, as {@code tcp.stream} and {@code udp.stream} count.
 */
public final class Conversation {

    private final int id;
    private final boolean tcp;
    private final int stream;
    private final int addressA;
    private final int portA;
    private final int addressB;
    private final int portB;
    private final TcpConversation sequence;
    private boolean quic;

    Conversation(int id, boolean tcp, int stream, int addressA, int portA, int addressB, int portB) {
        this.id = id;
        this.tcp = tcp;
        this.stream = stream;
        this.addressA = addressA;
        this.portA = portA;
        this.addressB = addressB;
        this.portB = portB;
        this.sequence = tcp ? new TcpConversation() : null;
    }

    public int id() {
        return id;
    }

    public boolean tcp() {
        return tcp;
    }

    public int stream() {
        return stream;
    }

    /** Address id of endpoint A in the store's address book. */
    public int addressA() {
        return addressA;
    }

    public int portA() {
        return portA;
    }

    public int addressB() {
        return addressB;
    }

    public int portB() {
        return portB;
    }

    /** The sequence state of a TCP conversation; null for UDP. */
    public TcpConversation sequence() {
        return sequence;
    }

    /** Writer thread only. */
    boolean quic() {
        return quic;
    }

    void markQuic() {
        quic = true;
    }
}
