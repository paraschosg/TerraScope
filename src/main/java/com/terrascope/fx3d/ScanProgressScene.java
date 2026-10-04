package com.terrascope.fx3d;

import com.terrascope.core.Fx;
import com.terrascope.fx3d.kit.Motion;
import com.terrascope.fx3d.kit.MotionSetting;
import com.terrascope.fx3d.kit.RenderMode;
import com.terrascope.fx3d.kit.SceneClock;
import com.terrascope.fx3d.kit.SceneSetup;
import com.terrascope.fx3d.radar.Radar3DView;
import com.terrascope.fx3d.radar.RadarFlatView;
import com.terrascope.fx3d.radar.RadarModel;
import com.terrascope.fx3d.radar.RadarView;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.layout.Region;

import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Shows a scan in progress: a sweep, and a mark for every host found.
 *
 * <p>A tilted radar disc (docs/DESIGN.md §G, Scan progress). The arc on the rim runs from 0 to the
 * fraction done. A host's bearing is the place of its address's last byte in a /24 and its ring is
 * 1 + (that byte mod 4), so the same host always appears in the same place; its size grows with its
 * open ports, and a host this account has not seen before is terracotta, ringed and sends a ripple.
 * Addresses that share a last byte share a mark, and above {@value RadarModel#BLIP_CAP} marks new
 * hosts join the nearest one. While the scene plays and scanning is true the sweep turns once per
 * four seconds and new marks grow in; otherwise nothing moves. With reduced motion there is no
 * sweep and no ripple, and marks appear at full size; the arc still follows the progress. When
 * this computer cannot draw 3D the same radar is drawn from above on a canvas.
 *
 * <p>Every method must be called on the JavaFX thread and throws {@link IllegalStateException}
 * otherwise. After {@link #dispose} every method does nothing.
 */
public final class ScanProgressScene implements Scene3D {

    private final RadarModel model = new RadarModel();
    private final RadarView view;
    private final SceneClock clock;
    private final MotionSetting motion;
    private final Region node;
    private String hoveredKey;
    private Consumer<String> onHostSelected = address -> { };
    private boolean disposed;

    public ScanProgressScene() {
        this(SceneSetup.detect());
    }

    ScanProgressScene(SceneSetup setup) {
        Fx.requireFxThread();
        view = setup.mode().flat()
                ? new RadarFlatView(setup.mode() == RenderMode.FLAT_HIGH_CONTRAST)
                : new Radar3DView();
        node = view.content();
        node.setAccessibleRole(AccessibleRole.IMAGE_VIEW);
        view.listen(new RadarView.Pointer() {
            @Override
            public void hovered(String blipKey) {
                hover(blipKey);
            }

            @Override
            public void clicked(String blipKey) {
                click(blipKey);
            }
        });
        clock = new SceneClock(node, setup.frames(), (time, elapsed) -> view.draw(model, time, motion(), hoveredKey));
        motion = new MotionSetting(setup.systemReducedMotion(), this::redraw);
        redraw();
    }

    /** Back to the idle state with no hosts. */
    public void reset() {
        if (inactive()) {
            return;
        }
        model.reset();
        hoveredKey = null;
        redraw();
    }

    /** The sweep turns while scanning is true. */
    public void setScanning(boolean scanning) {
        if (inactive()) {
            return;
        }
        model.setScanning(scanning);
        redraw();
    }

    /** @param fraction 0..1 */
    public void setProgress(double fraction) {
        if (inactive()) {
            return;
        }
        model.setProgress(fraction);
        redraw();
    }

    /**
     * Marks a host. The position is derived from the address so that the same host always appears
     * in the same place. Repeated calls for one address update its mark.
     *
     * @param openPorts number of open ports known so far
     * @param fresh     true when this account has not seen the device before
     */
    public void hostFound(String address, String label, int openPorts, boolean fresh) {
        if (inactive()) {
            return;
        }
        boolean animate = motion() == Motion.FULL && model.scanning();
        model.hostFound(address, label, openPorts, fresh, clock.time(), animate);
        redraw();
    }

    /** Highlights the mark of this address; null clears. Does not call the handler. */
    public void select(String address) {
        if (inactive()) {
            return;
        }
        model.select(address);
        redraw();
    }

    /** Called with the address when the user clicks a host mark. */
    public void setOnHostSelected(Consumer<String> handler) {
        if (!inactive()) {
            onHostSelected = handler == null ? address -> { } : handler;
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
        redraw();
    }

    @Override
    public void pause() {
        if (inactive()) {
            return;
        }
        clock.pause();
        redraw();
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
        onHostSelected = address -> { };
        view.dispose();
    }

    /**
     * Brings the scene to a moment and draws it, as its timer would: the sweep turns and new blips
     * grow with scene time. For tests and snapshots, whose scene gets no frames because it is not
     * in a showing window; a moment earlier than the scene time draws the present again.
     */
    public void advanceTo(double seconds) {
        if (!inactive()) {
            clock.advanceTo(seconds);
        }
    }

    SceneClock clock() {
        return clock;
    }

    RadarModel model() {
        return model;
    }

    void hover(String blipKey) {
        if (disposed) {
            return;
        }
        String next = model.blipByKey(blipKey) == null ? null : blipKey;
        if (!Objects.equals(next, hoveredKey)) {
            hoveredKey = next;
            redraw();
        }
    }

    void click(String blipKey) {
        if (disposed) {
            return;
        }
        RadarModel.Blip blip = model.blipByKey(blipKey);
        if (blip == null) {
            return;
        }
        model.selectKey(blip.key());
        redraw();
        onHostSelected.accept(blip.address());
    }

    private boolean inactive() {
        Fx.requireFxThread();
        return disposed;
    }

    private Motion motion() {
        return Motion.of(clock.playing(), motion.reduced());
    }

    private void redraw() {
        if (disposed) {
            return;
        }
        view.draw(model, clock.time(), motion(), hoveredKey);
        describe();
    }

    private void describe() {
        int hosts = model.hostCount();
        String text = String.format(Locale.ROOT, "Scan progress: %d percent%s, %d %s found",
                Math.round(model.progress() * 100), model.scanning() ? ", scanning" : "",
                hosts, hosts == 1 ? "host" : "hosts");
        int fresh = model.freshCount();
        if (fresh > 0) {
            text += ", " + fresh + " new";
        }
        String previous = node.getAccessibleText();
        String next = text + ". The device list shows every host.";
        if (!next.equals(previous)) {
            node.setAccessibleText(next);
        }
    }
}
