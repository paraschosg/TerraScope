package com.terrascope.fx3d.kit;

import javafx.scene.Node;

/**
 * The time of one scene and its single timer. Scene time only passes while the timer runs, so a
 * scene that was paused or hidden continues where it stopped instead of catching up.
 *
 * <p>The timer runs while the scene plays and its node can be seen (see {@link AnimationGate}).
 * Tests and snapshots move the time with {@link #advanceTo} and get exactly the frame a running
 * timer would have drawn at that moment.
 */
public final class SceneClock {

    /** Draws one frame. Called on the JavaFX thread. */
    @FunctionalInterface
    public interface Listener {

        /**
         * @param time    scene time in seconds; never runs backwards
         * @param elapsed seconds since the previous frame; 0 for the first frame after a start
         */
        void frame(double time, double elapsed);
    }

    private final Listener listener;
    private final FrameLoop loop;
    private final AnimationGate gate;
    private double time;

    /** @param node the node whose visibility decides whether the timer may run */
    public SceneClock(Node node, FrameSource.Factory frames, Listener listener) {
        this.listener = listener;
        this.loop = new FrameLoop(frames, this::tick);
        this.gate = new AnimationGate(node, loop::setOnScreen);
    }

    public void play() {
        loop.play();
    }

    public void pause() {
        loop.pause();
    }

    /** Stops the timer for good and stops watching the node. */
    public void close() {
        loop.close();
        gate.close();
    }

    /** True after {@link #play} until {@link #pause} or {@link #close}. */
    public boolean playing() {
        return loop.playing();
    }

    /** True while the timer runs. */
    public boolean running() {
        return loop.running();
    }

    public double time() {
        return time;
    }

    /**
     * Brings the scene to a moment and draws it, as the timer would. A moment earlier than now
     * draws the present again.
     */
    public void advanceTo(double seconds) {
        double target = Double.isNaN(seconds) ? time : Math.max(time, seconds);
        double elapsed = target - time;
        time = target;
        listener.frame(time, elapsed);
    }

    private void tick(double elapsed) {
        time += elapsed;
        listener.frame(time, elapsed);
    }
}
