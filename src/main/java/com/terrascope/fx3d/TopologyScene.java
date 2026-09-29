package com.terrascope.fx3d;

import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.topology.TopologyGraph;
import javafx.scene.Node;

import java.util.function.Consumer;

/** The interactive network map: gateway at the centre, hosts around it. */
public final class TopologyScene implements Scene3D {

    /** Which nodes carry a label. */
    public enum LabelMode {
        /** Gateway, this computer, group hubs and the selection. */
        KEY,
        /** Every node, up to the label cap. */
        ALL
    }

    private final Node node = Placeholder.of("Topology");

    public TopologyScene() {
    }

    /** Replaces the map. Nodes that stay keep their place; selection is kept when its node still exists. */
    public void setGraph(TopologyGraph graph) {
    }

    /** True = card size: gateway label only, no interaction. */
    public void setCompact(boolean compact) {
    }

    /** Default {@link LabelMode#KEY}. */
    public void setLabelMode(LabelMode mode) {
    }

    /** Selects a node without moving the camera; null clears the selection. Does not call the handler. */
    public void select(String nodeId) {
    }

    /** Selects a node and moves the camera to it. Does not call the handler. */
    public void focusOn(String nodeId) {
    }

    /** One step closer, the same as one notch of the mouse wheel. */
    public void zoomIn() {
    }

    /** One step farther. */
    public void zoomOut() {
    }

    /** Returns the camera to the overview. */
    public void resetView() {
    }

    /** Called with the node id when the user selects a node, and with null when the selection is cleared. */
    public void setOnNodeSelected(Consumer<String> handler) {
    }

    /** Called with the node id when the user double-clicks a node. */
    public void setOnNodeActivated(Consumer<String> handler) {
    }

    /** Shows traffic travelling from one node to another. Unknown ids are ignored. */
    public void pulse(String fromNodeId, String toNodeId, ProtocolFamily family) {
    }

    @Override
    public Node node() {
        return node;
    }

    @Override
    public void play() {
    }

    @Override
    public void pause() {
    }

    @Override
    public void setReducedMotion(boolean reduced) {
    }

    @Override
    public void dispose() {
    }
}
