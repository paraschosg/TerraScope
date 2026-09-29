package com.terrascope.fx3d;

import com.terrascope.model.capture.FlowSample;
import javafx.scene.Node;

import java.util.Collection;
import java.util.List;

/** Shows live traffic during a capture: who talks to whom, and how much. */
public final class TrafficScene implements Scene3D {

    private final Node node = Placeholder.of("Traffic");

    public TrafficScene() {
    }

    /** Back to the idle state with no traffic. */
    public void reset() {
    }

    /** The addresses of this computer, drawn at the centre. */
    public void setLocalAddresses(Collection<String> addresses) {
    }

    /** Traffic since the previous call; call at most about ten times per second. */
    public void tick(List<FlowSample> flows) {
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
