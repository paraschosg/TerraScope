package com.terrascope.fx3d.kit;

/**
 * A label that a scene would like to show next to a point of its world.
 *
 * @param key      identity of the labelled thing; at most one label per key is placed
 * @param text     one line
 * @param priority smaller is more important, see the constants; among equals the nearest wins
 * @param pinned   true = shown even when it has to cover something: the hovered and the selected node
 * @param radius   radius of the labelled thing in world units; the label keeps clear of it
 */
public record LabelRequest(
        String key,
        String text,
        LabelStyle style,
        int priority,
        boolean pinned,
        double x,
        double y,
        double z,
        double radius) {

    public static final int HOVERED = 0;
    public static final int SELECTED = 1;
    public static final int GATEWAY = 2;
    public static final int THIS_COMPUTER = 3;
    public static final int HUB = 4;
    public static final int HOST = 5;

    /** Things of this priority or better are never covered by the label of something else. */
    static final int LAST_OBSTACLE = HUB;
}
