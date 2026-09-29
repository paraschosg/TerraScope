package com.terrascope.model.topology;

/**
 * A node of the network map.
 *
 * @param id       stable identity (device key or address); used for selection and pulses
 * @param label    primary text, e.g. a device name
 * @param sublabel secondary text, e.g. the address; may be empty
 * @param weight   0..1 visual emphasis (e.g. share of open ports); scenes map it to size
 * @param group    nodes with the same group are placed together (e.g. the subnet); may be empty
 */
public record TopoNode(
        String id,
        String label,
        String sublabel,
        NodeRole role,
        NodeStatus status,
        double weight,
        String group) {

    public TopoNode {
        weight = Math.clamp(weight, 0.0, 1.0);
        sublabel = sublabel == null ? "" : sublabel;
        group = group == null ? "" : group;
    }
}
