package com.terrascope.fx3d;

import com.terrascope.core.Fx;
import com.terrascope.fx3d.kit.MotionSetting;
import com.terrascope.fx3d.kit.Motion;
import com.terrascope.fx3d.kit.OrbitCamera;
import com.terrascope.fx3d.kit.RenderMode;
import com.terrascope.fx3d.kit.SceneClock;
import com.terrascope.fx3d.kit.SceneSetup;
import com.terrascope.fx3d.map.Map3DRenderer;
import com.terrascope.fx3d.map.MapFlatRenderer;
import com.terrascope.fx3d.map.MapLabels;
import com.terrascope.fx3d.map.MapNode;
import com.terrascope.fx3d.map.MapRenderer;
import com.terrascope.fx3d.map.MapScene;
import com.terrascope.fx3d.topology.TopologyLayout;
import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.topology.NodeRole;
import com.terrascope.model.topology.TopologyGraph;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.layout.Region;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * The interactive network map: gateway at the centre, hosts around it.
 *
 * <p>Layout (docs/DESIGN.md §G): the gateway in the centre, this computer and group hubs on the
 * first ring, hosts on the outer rings in the sector of their group, each in a place that follows
 * from its id and stays while the node stays. At most {@value TopologyLayout#NODE_CAP} nodes are
 * drawn; above that the least important hosts of a group are folded into its hub or into an
 * aggregate {@code GROUP} node whose id starts with {@value TopologyLayout#AGGREGATE_PREFIX}.
 * Ids of folded hosts are understood by {@link #select}, {@link #focusOn} and {@link #pulse}.
 *
 * <p>The only idle motion is the gateway beacon; pulses fly only while the scene plays. With
 * reduced motion there is no beacon and no pulse: the links that carried traffic are drawn thick,
 * refreshed each second. The mouse: hover shows a label, click selects, double-click activates,
 * drag orbits, the wheel zooms. When this computer cannot draw 3D the same map is drawn from
 * above on a canvas.
 *
 * <p>Every method must be called on the JavaFX thread and throws {@link IllegalStateException}
 * otherwise. After {@link #dispose} every method does nothing.
 */
public final class TopologyScene implements Scene3D {

    /** Which nodes carry a label. */
    public enum LabelMode {
        /** Gateway, this computer, group hubs and the selection. */
        KEY,
        /** Every node, up to the label cap. */
        ALL
    }

    private final MapRenderer renderer;
    private final MapScene map;
    private final TopologyLayout layout = new TopologyLayout();
    private final SceneClock clock;
    private final MotionSetting motion;
    private final Region node;
    private TopologyLayout.Result laidOut;
    private boolean compact;
    private LabelMode labelMode = LabelMode.KEY;
    private boolean disposed;

    public TopologyScene() {
        this(SceneSetup.detect());
    }

    TopologyScene(SceneSetup setup) {
        Fx.requireFxThread();
        OrbitCamera camera = MapScene.newCamera(MapScene.TOPOLOGY);
        renderer = setup.mode().flat()
                ? new MapFlatRenderer(camera, setup.mode() == RenderMode.FLAT_HIGH_CONTRAST)
                : new Map3DRenderer(camera);
        map = new MapScene(renderer, camera, MapScene.TOPOLOGY);
        node = renderer.content();
        node.setAccessibleRole(AccessibleRole.IMAGE_VIEW);
        clock = new SceneClock(node, setup.frames(), map::frame);
        motion = new MotionSetting(setup.systemReducedMotion(), this::applyMotion);
        laidOut = layout.layOut(TopologyGraph.empty());
        describe();
    }

    /** Replaces the map. Nodes that stay keep their place; selection is kept when its node still exists. */
    public void setGraph(TopologyGraph graph) {
        if (inactive()) {
            return;
        }
        Objects.requireNonNull(graph, "graph");
        laidOut = layout.layOut(graph);
        map.show(laidOut.picture());
        describe();
    }

    /** True = card size: gateway label only, no interaction. */
    public void setCompact(boolean compact) {
        if (inactive()) {
            return;
        }
        this.compact = compact;
        map.setPointerEnabled(!compact);
        applyReach();
        applyMotion();
    }

    /** Default {@link LabelMode#KEY}. */
    public void setLabelMode(LabelMode mode) {
        if (inactive()) {
            return;
        }
        labelMode = Objects.requireNonNull(mode, "mode");
        applyReach();
    }

    /** Selects a node without moving the camera; null clears the selection. Does not call the handler. */
    public void select(String nodeId) {
        if (inactive()) {
            return;
        }
        map.select(laidOut.shownId(nodeId));
    }

    /**
     * Selects a node and moves the camera to it: a glide while the scene plays on screen with full
     * motion, else at once (a scene off screen or in a snapshot gets no frame to glide with). Does
     * not call the handler.
     */
    public void focusOn(String nodeId) {
        if (inactive()) {
            return;
        }
        map.focusOn(laidOut.shownId(nodeId));
        finishMoveWithoutFrames();
    }

    /** One step closer, the same as one notch of the mouse wheel. */
    public void zoomIn() {
        if (!inactive()) {
            map.zoom(1);
        }
    }

    /** One step farther. */
    public void zoomOut() {
        if (!inactive()) {
            map.zoom(-1);
        }
    }

    /** Returns the camera to the overview; at once when the scene gets no frames (see {@link #focusOn}). */
    public void resetView() {
        if (!inactive()) {
            map.resetView();
            finishMoveWithoutFrames();
        }
    }

    /** Called with the node id when the user selects a node, and with null when the selection is cleared. */
    public void setOnNodeSelected(Consumer<String> handler) {
        if (!inactive()) {
            map.onSelected(handler);
        }
    }

    /** Called with the node id when the user double-clicks a node. */
    public void setOnNodeActivated(Consumer<String> handler) {
        if (!inactive()) {
            map.onActivated(handler);
        }
    }

    /** Shows traffic travelling from one node to another. Unknown ids are ignored. */
    public void pulse(String fromNodeId, String toNodeId, ProtocolFamily family) {
        if (inactive()) {
            return;
        }
        map.pulse(laidOut.shownId(fromNodeId), laidOut.shownId(toNodeId), family);
    }

    @Override
    public Node node() {
        return node;
    }

    /** Starts the beacon and lets pulses fly. In compact mode the map holds still and this does nothing. */
    @Override
    public void play() {
        if (inactive()) {
            return;
        }
        clock.play();
        applyMotion();
    }

    @Override
    public void pause() {
        if (inactive()) {
            return;
        }
        clock.pause();
        applyMotion();
    }

    @Override
    public void setReducedMotion(boolean reduced) {
        if (!inactive()) {
            motion.request(reduced);
        }
    }

    @Override
    public void dispose() {
        Fx.requireFxThread();
        if (disposed) {
            return;
        }
        disposed = true;
        clock.close();
        motion.close();
        map.onSelected(null);
        map.onActivated(null);
        renderer.dispose();
    }

    /**
     * Brings the scene to a moment and draws it, as its timer would: pulses fly and the beacon grows
     * with scene time. For tests and snapshots, whose scene gets no frames because it is not in a
     * showing window; a moment earlier than the scene time draws the present again.
     */
    public void advanceTo(double seconds) {
        if (!inactive()) {
            clock.advanceTo(seconds);
        }
    }

    SceneClock clock() {
        return clock;
    }

    MapScene map() {
        return map;
    }

    TopologyLayout.Result laidOut() {
        return laidOut;
    }

    private boolean inactive() {
        Fx.requireFxThread();
        return disposed;
    }

    /** A camera glide only ends through frames; without a running timer it would stay where it began. */
    private void finishMoveWithoutFrames() {
        if (!clock.running()) {
            map.finishCameraMove();
        }
    }

    private void applyReach() {
        MapLabels.Reach reach;
        if (compact) {
            reach = MapLabels.Reach.GATEWAY_ONLY;
        } else {
            reach = labelMode == LabelMode.ALL ? MapLabels.Reach.ALL : MapLabels.Reach.KEY;
        }
        map.setReach(reach);
    }

    private void applyMotion() {
        if (disposed) {
            return;
        }
        if (compact && clock.playing()) {
            clock.pause();
        }
        map.setMotion(Motion.of(clock.playing(), motion.reduced()));
    }

    private void describe() {
        int devices = 0;
        int fresh = 0;
        int offline = 0;
        String gateway = null;
        for (MapNode each : laidOut.picture().nodes()) {
            if (each.role() == NodeRole.HOST) {
                devices++;
                fresh += each.fresh() ? 1 : 0;
                offline += each.dimmed() ? 1 : 0;
            } else if (each.role() == NodeRole.GATEWAY && gateway == null) {
                gateway = each.label().isBlank() ? each.id() : each.label();
            }
        }
        devices += laidOut.folded();
        StringBuilder text = new StringBuilder("Network map: ")
                .append(devices).append(devices == 1 ? " device" : " devices");
        if (fresh > 0) {
            text.append(", ").append(fresh).append(" new");
        }
        if (offline > 0) {
            text.append(", ").append(offline).append(" offline or unknown");
        }
        if (gateway != null) {
            text.append(", gateway ").append(gateway);
        }
        if (laidOut.folded() > 0) {
            text.append(". ").append(laidOut.folded()).append(" hosts are grouped to keep the map readable");
        }
        text.append(". The device list shows every device.");
        node.setAccessibleText(text.toString());
    }
}
