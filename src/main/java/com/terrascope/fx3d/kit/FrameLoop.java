package com.terrascope.fx3d.kit;

import java.util.function.DoubleConsumer;

/**
 * The single timer of a scene. It runs while three things hold: the scene was asked to play, its
 * node can be seen, and the loop was not closed. The frame source is made on the first start, so
 * a scene that never plays never has a timer.
 */
public final class FrameLoop {

    /** A frame never reports more than this, so a stall does not make the picture jump. */
    public static final double LONGEST_FRAME_SECONDS = 0.1;

    private final FrameSource.Factory factory;
    private final DoubleConsumer onFrame;
    private FrameSource source;
    private boolean playing;
    private boolean onScreen;
    private boolean closed;
    private boolean running;
    private long previous = -1;

    /** @param onFrame receives the seconds since the previous frame, 0 for the first frame after a start */
    public FrameLoop(FrameSource.Factory factory, DoubleConsumer onFrame) {
        this.factory = factory;
        this.onFrame = onFrame;
    }

    public void play() {
        playing = true;
        update();
    }

    public void pause() {
        playing = false;
        update();
    }

    /** Told by the {@link AnimationGate}. */
    public void setOnScreen(boolean onScreen) {
        this.onScreen = onScreen;
        update();
    }

    /** Stops for good; later calls change nothing. */
    public void close() {
        closed = true;
        update();
        source = null;
    }

    /** True after {@link #play} until {@link #pause}, whether or not the timer runs. */
    public boolean playing() {
        return playing && !closed;
    }

    /** True while the timer runs. */
    public boolean running() {
        return running;
    }

    private void update() {
        boolean wanted = playing && onScreen && !closed;
        if (wanted == running) {
            return;
        }
        running = wanted;
        if (wanted) {
            if (source == null) {
                source = factory.create(this::frame);
            }
            previous = -1;
            source.start();
        } else if (source != null) {
            source.stop();
        }
    }

    private void frame(long now) {
        if (!running) {
            return;
        }
        double seconds = previous < 0 ? 0 : Math.clamp((now - previous) / 1e9, 0.0, LONGEST_FRAME_SECONDS);
        previous = now;
        onFrame.accept(seconds);
    }
}
