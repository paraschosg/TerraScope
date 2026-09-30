package com.terrascope.fx3d.kit;

import javafx.application.Platform;
import javafx.beans.value.ObservableValue;

import java.time.Clock;
import java.util.Objects;

/**
 * What a scene takes from its surroundings. The app uses {@link #detect()}; tests hand in their
 * own frames, motion setting and clock.
 *
 * @param mode                how the scene draws itself
 * @param frames              makes the timer of the scene
 * @param systemReducedMotion the reduced-motion setting of the operating system
 * @param clock               wall time, for what expires after a number of seconds of silence
 */
public record SceneSetup(
        RenderMode mode,
        FrameSource.Factory frames,
        ObservableValue<Boolean> systemReducedMotion,
        Clock clock) {

    public SceneSetup {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(frames, "frames");
        Objects.requireNonNull(systemReducedMotion, "systemReducedMotion");
        Objects.requireNonNull(clock, "clock");
    }

    /** The setup of a scene created now on this computer. Call on the JavaFX thread. */
    public static SceneSetup detect() {
        return new SceneSetup(RenderMode.detect(), FrameSource::ofToolkit,
                Platform.getPreferences().reducedMotionProperty(), Clock.systemUTC());
    }
}
