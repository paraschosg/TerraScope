package com.terrascope.model.ids;

/**
 * A behavioural detector: a pattern over many packets that no single rule can express.
 *
 * @param id          stable identity, e.g. "arp-spoofing"
 * @param name        "ARP spoofing"
 * @param description one or two sentences on what it watches for
 * @param enabled     whether it runs
 */
public record Detector(String id, String name, String description, boolean enabled) {

    public Detector withEnabled(boolean on) {
        return new Detector(id, name, description, on);
    }
}
