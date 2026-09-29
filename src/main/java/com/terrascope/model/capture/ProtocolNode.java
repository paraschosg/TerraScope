package com.terrascope.model.capture;

import java.util.List;

/** A node of the protocol hierarchy: packets and bytes that contain this protocol. */
public record ProtocolNode(String name, long packets, long bytes, List<ProtocolNode> children) {

    public ProtocolNode {
        children = List.copyOf(children);
    }
}
