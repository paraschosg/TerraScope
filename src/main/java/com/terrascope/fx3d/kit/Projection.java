package com.terrascope.fx3d.kit;

/**
 * Maps points of the world to pixels of the view. The result of the last {@link #project} call
 * is read from the accessors, so projecting hundreds of points per frame allocates nothing.
 * Not thread-safe.
 */
public interface Projection {

    /**
     * @return false when the point cannot be seen from the camera at all (it is behind it); the
     *         accessors are then undefined
     */
    boolean project(double x, double y, double z);

    /** Horizontal pixel of the last projected point, 0 = left edge of the view. */
    double screenX();

    /** Vertical pixel of the last projected point, 0 = top edge of the view. */
    double screenY();

    /** Distance of the last projected point from the viewer; smaller is nearer. */
    double depth();

    /** Pixels that one world unit covers at the last projected point. */
    double pixelsPerUnit();
}
