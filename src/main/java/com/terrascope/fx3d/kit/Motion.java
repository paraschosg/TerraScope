package com.terrascope.fx3d.kit;

/** How much a scene may move right now. */
public enum Motion {

    /** The scene is paused: nothing moves, changes apply at once. */
    STILL,
    /** The scene plays with reduced motion: no idle motion, no transitions, static equivalents. */
    REDUCED,
    /** The scene plays. */
    FULL;

    public static Motion of(boolean playing, boolean reduced) {
        if (!playing) {
            return STILL;
        }
        return reduced ? REDUCED : FULL;
    }
}
