package com.terrascope.model.topology;

/** An undirected connection between two nodes of the map. */
public record TopoLink(String fromId, String toId) {
}
