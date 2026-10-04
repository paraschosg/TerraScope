package com.terrascope.fx3d;

import com.terrascope.core.Fx;
import com.terrascope.fx3d.kit.Motion;
import com.terrascope.fx3d.kit.MotionSetting;
import com.terrascope.fx3d.kit.OrbitCamera;
import com.terrascope.fx3d.kit.RenderMode;
import com.terrascope.fx3d.kit.SceneClock;
import com.terrascope.fx3d.kit.SceneSetup;
import com.terrascope.fx3d.map.Map3DRenderer;
import com.terrascope.fx3d.map.MapFlatRenderer;
import com.terrascope.fx3d.map.MapLabels;
import com.terrascope.fx3d.map.MapPicture;
import com.terrascope.fx3d.map.MapRenderer;
import com.terrascope.fx3d.map.MapScene;
import com.terrascope.fx3d.signal.SignalLayout;
import com.terrascope.model.wifi.WifiNetwork;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.layout.Region;

import java.util.List;
import java.util.function.Consumer;

/**
 * The Wi-Fi networks this computer hears, as a still picture around it: this computer in the
 * centre, each network on the rings by its signal strength (closer = stronger, one ring per
 * 10 dB), at a bearing that follows from its strongest radio's address. Colour is the band,
 * shape the protection (sphere: WPA2 or better; prism: WEP or WPA; sphere with a ground ring:
 * open). The connected network is joined to the centre. See {@link SignalLayout}.
 *
 * <p>There is no idle motion: nothing moves unless a new survey moves it, and reduced motion
 * changes nothing visible. Without 3D the same layout is drawn from above on a canvas.
 *
 * <p>Every method must be called on the JavaFX thread. After {@link #dispose} every method does
 * nothing.
 */
public final class SignalScene implements Scene3D {

    /** Still, selectable, no beacon, no pulses; the camera looks down a little more than the map. */
    static final MapScene.Traits SIGNAL = new MapScene.Traits(false, false, true, false, false, 1, 18, -40);

    private final SignalLayout layout = new SignalLayout();
    private final MapRenderer renderer;
    private final MapScene map;
    private final SceneClock clock;
    private final MotionSetting motion;
    private final Region node;
    private MapPicture picture = MapPicture.empty();
    private Consumer<String> onSelected = id -> { };
    private boolean disposed;

    public SignalScene() {
        this(SceneSetup.detect());
    }

    SignalScene(SceneSetup setup) {
        Fx.requireFxThread();
        OrbitCamera camera = MapScene.newCamera(SIGNAL);
        renderer = setup.mode().flat()
                ? new MapFlatRenderer(camera, setup.mode() == RenderMode.FLAT_HIGH_CONTRAST)
                : new Map3DRenderer(camera);
        map = new MapScene(renderer, camera, SIGNAL);
        map.setReach(MapLabels.Reach.ALL);
        map.onSelected(this::clicked);
        node = renderer.content();
        node.setAccessibleRole(AccessibleRole.IMAGE_VIEW);
        clock = new SceneClock(node, setup.frames(), map::frame);
        motion = new MotionSetting(setup.systemReducedMotion(), this::applyMotion);
        show(List.of());
    }

    /** The networks of the latest survey. Keeps the selection when the network is still there. */
    public void setNetworks(List<WifiNetwork> networks) {
        if (inactive()) {
            return;
        }
        show(networks);
    }

    /** Highlights a network by {@link WifiNetwork#id()}; null clears. Does not call the handler. */
    public void select(String networkId) {
        if (inactive()) {
            return;
        }
        map.select(picture.has(networkId) ? networkId : null);
    }

    /** The selected network's id, or null. */
    public String selectedId() {
        return disposed ? null : map.selectedId();
    }

    /** Called with the network id when the user clicks a network, null when they click empty ground. */
    public void setOnNetworkSelected(Consumer<String> handler) {
        if (!inactive()) {
            onSelected = handler == null ? id -> { } : handler;
        }
    }

    /** What the scene shows now; for tests. */
    public MapPicture picture() {
        return picture;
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
        onSelected = id -> { };
        renderer.dispose();
    }

    private void show(List<WifiNetwork> networks) {
        String selected = map.selectedId();
        picture = layout.layOut(networks);
        map.show(picture);
        if (selected != null && picture.has(selected)) {
            map.select(selected);
        }
        describe(networks);
    }

    private void clicked(String id) {
        if (id != null && id.equals(SignalLayout.THIS_COMPUTER)) {
            return;
        }
        onSelected.accept(id);
    }

    private void applyMotion() {
        if (!disposed) {
            map.setMotion(Motion.of(clock.playing(), motion.reduced()));
        }
    }

    private void describe(List<WifiNetwork> networks) {
        if (networks.isEmpty()) {
            node.setAccessibleText("Signal map: no networks heard.");
            return;
        }
        WifiNetwork strongest = networks.stream()
                .min((a, b) -> WifiNetwork.STRONGEST_FIRST.compare(a.strongest(), b.strongest())).orElseThrow();
        node.setAccessibleText("Signal map: " + networks.size() + (networks.size() == 1 ? " network" : " networks")
                + " around this computer; strongest " + strongest.displayName() + " at "
                + strongest.strongest().signalDbm() + " dBm.");
    }

    private boolean inactive() {
        Fx.requireFxThread();
        return disposed;
    }
}
