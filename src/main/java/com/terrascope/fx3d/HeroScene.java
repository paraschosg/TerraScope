package com.terrascope.fx3d;

import com.terrascope.core.Fx;
import com.terrascope.fx3d.hero.Globe3DView;
import com.terrascope.fx3d.hero.GlobeFlatView;
import com.terrascope.fx3d.hero.GlobeModel;
import com.terrascope.fx3d.hero.GlobeView;
import com.terrascope.fx3d.kit.Motion;
import com.terrascope.fx3d.kit.MotionSetting;
import com.terrascope.fx3d.kit.RenderMode;
import com.terrascope.fx3d.kit.SceneClock;
import com.terrascope.fx3d.kit.SceneSetup;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.layout.Region;

/**
 * The sign-in screen's visual. Purely decorative: it shows no data.
 *
 * <p>A pale globe with a graticule, hosts joined by lifted arcs and satellites on three tilted
 * orbits (docs/DESIGN.md §G). It sits in the space left of the sign-in card and never takes the
 * mouse. While it plays the globe turns six degrees per second and the satellites orbit; with
 * reduced motion, or paused, it holds still where it is. When this computer cannot draw 3D the
 * same globe is drawn flat on a canvas.
 *
 * <p>Every method must be called on the JavaFX thread and throws {@link IllegalStateException}
 * otherwise. After {@link #dispose} every method does nothing.
 */
public final class HeroScene implements Scene3D {

    private static final long SEED = 11;

    private final GlobeView view;
    private final SceneClock clock;
    private final MotionSetting motion;
    private final Region node;
    private double shownTime;
    private boolean disposed;

    public HeroScene() {
        this(SceneSetup.detect());
    }

    HeroScene(SceneSetup setup) {
        Fx.requireFxThread();
        GlobeModel model = new GlobeModel(SEED);
        view = setup.mode().flat()
                ? new GlobeFlatView(model, setup.mode() == RenderMode.FLAT_HIGH_CONTRAST)
                : new Globe3DView(model);
        node = view.content();
        node.setMouseTransparent(true);
        node.setFocusTraversable(false);
        node.setAccessibleRole(AccessibleRole.IMAGE_VIEW);
        node.setAccessibleText("Decorative picture of a globe with connected devices");
        clock = new SceneClock(node, setup.frames(), this::frame);
        motion = new MotionSetting(setup.systemReducedMotion(), () -> { });
        view.draw(shownTime);
    }

    @Override
    public Node node() {
        return node;
    }

    @Override
    public void play() {
        if (!inactive()) {
            clock.play();
        }
    }

    @Override
    public void pause() {
        if (!inactive()) {
            clock.pause();
        }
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
        view.dispose();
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

    /** The time the picture shows: it only moves on while the scene plays with full motion. */
    double shownTime() {
        return shownTime;
    }

    private void frame(double time, double elapsed) {
        if (Motion.of(clock.playing(), motion.reduced()) == Motion.FULL && elapsed > 0) {
            shownTime += elapsed;
            view.draw(shownTime);
        }
    }

    private boolean inactive() {
        Fx.requireFxThread();
        return disposed;
    }
}
