package com.terrascope.fx3d.kit;

/**
 * Notices when the JavaFX thread cannot keep up. A scene shares that thread with the rest of the
 * screen; when frames take longer than a 60 Hz display allows, something more important than
 * decoration needs the time, and the scene drops its pulses until frames are short again.
 *
 * <p>A display delivers a frame every 16.7 ms at best, so the budget counts as exceeded when the
 * smoothed frame time passes 21 ms, and as kept again below 18 ms.
 */
public final class FrameBudget {

    private static final double EXCEEDED_ABOVE_SECONDS = 0.021;
    private static final double KEPT_BELOW_SECONDS = 0.018;
    private static final double WEIGHT_OF_NEW_FRAME = 0.2;

    private double smoothed;
    private boolean exceeded;

    /** @param seconds time since the previous frame; 0 for the first frame after a start is ignored */
    public void frame(double seconds) {
        if (!(seconds > 0)) {
            return;
        }
        smoothed = smoothed == 0 ? seconds : smoothed + (seconds - smoothed) * WEIGHT_OF_NEW_FRAME;
        if (smoothed > EXCEEDED_ABOVE_SECONDS) {
            exceeded = true;
        } else if (smoothed < KEPT_BELOW_SECONDS) {
            exceeded = false;
        }
    }

    public boolean exceeded() {
        return exceeded;
    }

    /** Forgets what it measured, for a scene that comes back on screen. */
    public void reset() {
        smoothed = 0;
        exceeded = false;
    }
}
