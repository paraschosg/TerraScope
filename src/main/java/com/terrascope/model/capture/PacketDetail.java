package com.terrascope.model.capture;

import java.util.List;

/** A fully decoded packet: its layers, outermost first. Malformed layers are still listed. */
public record PacketDetail(PacketSummary summary, List<PacketLayer> layers) {

    public PacketDetail {
        layers = List.copyOf(layers);
    }
}
