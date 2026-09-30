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
import com.terrascope.fx3d.map.MapRenderer;
import com.terrascope.fx3d.map.MapScene;
import com.terrascope.fx3d.traffic.TrafficLayout;
import com.terrascope.fx3d.traffic.TrafficModel;
import com.terrascope.model.capture.FlowSample;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.layout.Region;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;

/**
 * Shows live traffic during a capture: who talks to whom, and how much.
 *
 * <p>This computer sits in the centre, peers of the local network on the inner ring and public
 * peers on the outer ring, each at a bearing that follows from its address; a peer's size is its
 * share of the bytes of the last ten seconds. A link appears with traffic and leaves after ten
 * seconds of silence. While the scene plays, each tick sends one pulse along every link that
 * carried traffic, in the colour of its busiest protocol family; pulses stop while the JavaFX
 * thread cannot keep up. With reduced motion there are no pulses: active links are drawn thick
 * and their peers show their rate, refreshed each second. At most {@value TrafficLayout#PEER_CAP}
 * peers are drawn; the quietest share one "Other" hub. A quiet network is a still picture.
 *
 * <p>Every method must be called on the JavaFX thread and throws {@link IllegalStateException}
 * otherwise. After {@link #dispose} every method does nothing.
 */
public final class TrafficScene implements Scene3D {

    /** How often the moving parts check whether a link fell silent, in seconds of scene time. */
    private static final double EXPIRY_CHECK_SECONDS = 0.25;

    private final Clock wallClock;
    private final TrafficModel model = new TrafficModel();
    private final TrafficLayout layout = new TrafficLayout();
    private final MapRenderer renderer;
    private final MapScene map;
    private final SceneClock clock;
    private final MotionSetting motion;
    private final Region node;
    private TrafficLayout.Result laidOut;
    private Instant laidOutAt = Instant.MIN;
    private double nextExpiryCheck;
    private Consumer<String> onPeerSelected = address -> { };
    private boolean disposed;

    public TrafficScene() {
        this(SceneSetup.detect());
    }

    TrafficScene(SceneSetup setup) {
        Fx.requireFxThread();
        wallClock = setup.clock();
        OrbitCamera camera = MapScene.newCamera(MapScene.TRAFFIC);
        renderer = setup.mode().flat()
                ? new MapFlatRenderer(camera, setup.mode() == RenderMode.FLAT_HIGH_CONTRAST)
                : new Map3DRenderer(camera);
        map = new MapScene(renderer, camera, MapScene.TRAFFIC);
        map.setReach(MapLabels.Reach.KEY);
        map.onSelected(this::clicked);
        node = renderer.content();
        node.setAccessibleRole(AccessibleRole.IMAGE_VIEW);
        clock = new SceneClock(node, setup.frames(), this::frame);
        motion = new MotionSetting(setup.systemReducedMotion(), this::applyMotion);
        relayOut(wallClock.instant());
    }

    /** Back to the idle state with no traffic. */
    public void reset() {
        if (inactive()) {
            return;
        }
        model.reset();
        relayOut(wallClock.instant());
    }

    /** The addresses of this computer, drawn at the centre. */
    public void setLocalAddresses(Collection<String> addresses) {
        if (inactive()) {
            return;
        }
        model.setLocalAddresses(addresses);
    }

    /** Traffic since the previous call; call at most about ten times per second. */
    public void tick(List<FlowSample> flows) {
        if (inactive()) {
            return;
        }
        Instant now = wallClock.instant();
        boolean changed = model.tick(flows, now);
        if (changed || !now.isBefore(laidOutAt.plus(TrafficLayout.ACTIVE))) {
            relayOut(now);
        }
        for (TrafficModel.Burst burst : model.lastBursts()) {
            map.pulse(laidOut.shownId(burst.from()), laidOut.shownId(burst.to()), burst.family());
        }
    }

    /** Called with the address when the user clicks a peer. */
    public void setOnPeerSelected(Consumer<String> handler) {
        if (!inactive()) {
            onPeerSelected = handler == null ? address -> { } : handler;
        }
    }

    @Override
    public Node node() {
        return node;
    }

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
        onPeerSelected = address -> { };
        renderer.dispose();
    }

    /** Brings the scene to a moment, as its timer would; for tests and snapshots. */
    void advanceTo(double seconds) {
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

    TrafficModel model() {
        return model;
    }

    private void frame(double time, double elapsed) {
        map.frame(time, elapsed);
        if (time >= nextExpiryCheck) {
            nextExpiryCheck = time + EXPIRY_CHECK_SECONDS;
            Instant now = wallClock.instant();
            if (model.expire(now)) {
                relayOut(now);
            }
        }
    }

    private void clicked(String nodeId) {
        if (nodeId != null && !nodeId.equals(TrafficModel.THIS_COMPUTER) && !nodeId.equals(TrafficLayout.OTHER)) {
            onPeerSelected.accept(nodeId);
        }
    }

    private void applyMotion() {
        if (disposed) {
            return;
        }
        map.setMotion(Motion.of(clock.playing(), motion.reduced()));
        relayOut(wallClock.instant());
    }

    private void relayOut(Instant now) {
        laidOut = layout.layOut(model, now, motion.reduced());
        laidOutAt = now;
        map.show(laidOut.picture());
        describe();
    }

    private void describe() {
        List<String> peers = model.peers();
        StringBuilder text = new StringBuilder("Live traffic: ");
        if (peers.isEmpty()) {
            text.append("no traffic in the last ten seconds.");
        } else {
            String busiest = peers.getFirst();
            for (String peer : peers) {
                if (model.bytesOf(peer) > model.bytesOf(busiest)) {
                    busiest = peer;
                }
            }
            text.append(peers.size()).append(peers.size() == 1 ? " peer" : " peers")
                    .append(" in the last ten seconds; busiest ").append(busiest)
                    .append(" at ").append(TrafficLayout.rate(model.bytesOf(busiest))).append('.');
        }
        node.setAccessibleText(text.toString());
    }

    private boolean inactive() {
        Fx.requireFxThread();
        return disposed;
    }
}
