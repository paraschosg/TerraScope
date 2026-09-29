package com.terrascope.model.capture;

import java.util.List;

/**
 * One protocol layer of a decoded packet.
 *
 * @param name      e.g. "Transmission Control Protocol"
 * @param summary   e.g. "Src Port: 443, Dst Port: 51234, Seq: 1, Ack: 518, Len: 0"
 * @param offset    first byte of the layer within the captured bytes
 * @param length    bytes of the layer's header (not including the layers it carries)
 * @param family    drives the mark of the layer row (Ethernet LINK, IPv4 OTHER, TCP TCP, TLS SECURE)
 * @param malformed true when the layer could not be decoded completely; offset and length then
 *                  cover the bytes that are present
 */
public record PacketLayer(
        String name,
        String summary,
        int offset,
        int length,
        ProtocolFamily family,
        boolean malformed,
        List<PacketField> fields) {

    public PacketLayer {
        fields = List.copyOf(fields);
    }
}
