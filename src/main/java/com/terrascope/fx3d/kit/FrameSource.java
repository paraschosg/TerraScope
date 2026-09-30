package com.terrascope.fx3d.kit;

import javafx.animation.AnimationTimer;

import java.util.function.LongConsumer;

/**
 * Calls back once per frame of the display while it is started. The real one is an
 * {@link AnimationTimer}; tests drive a scene with their own.
 */
public interface FrameSource {

    void start();

    void stop();

    /** Makes a source that reports the time of each frame in nanoseconds. */
    @FunctionalInterface
    interface Factory {
        FrameSource create(LongConsumer onFrame);
    }

    /** The frames of the JavaFX toolkit. Made and used on the JavaFX thread. */
    static FrameSource ofToolkit(LongConsumer onFrame) {
        AnimationTimer timer = new AnimationTimer() {
            @Override
            public void handle(long now) {
                onFrame.accept(now);
            }
        };
        return new FrameSource() {
            @Override
            public void start() {
                timer.start();
            }

            @Override
            public void stop() {
                timer.stop();
            }
        };
    }
}
