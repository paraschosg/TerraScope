package com.terrascope.fx3d.kit;

/**
 * The view from straight above: the ground plane turned by the yaw of the camera and scaled.
 * What is nearest to the 3D camera is lowest on the screen, so both views show the same
 * arrangement. Heights are ignored.
 */
public final class FlatProjection implements Projection {

    private double cos = 1;
    private double sin;
    private double pivotX;
    private double pivotZ;
    private double scale = 1;
    private double centreX;
    private double centreY;

    private double screenX;
    private double screenY;
    private double depth;

    /**
     * @param yawDegrees    yaw of the camera
     * @param pixelsPerUnit pixels that one world unit covers
     * @param centreX       pixel the pivot appears at
     */
    public void update(double yawDegrees, double pivotX, double pivotZ, double pixelsPerUnit,
                       double centreX, double centreY) {
        double yaw = Math.toRadians(yawDegrees);
        this.cos = Math.cos(yaw);
        this.sin = Math.sin(yaw);
        this.pivotX = pivotX;
        this.pivotZ = pivotZ;
        this.scale = pixelsPerUnit;
        this.centreX = centreX;
        this.centreY = centreY;
    }

    @Override
    public boolean project(double x, double y, double z) {
        double dx = x - pivotX;
        double dz = z - pivotZ;
        double right = dx * cos - dz * sin;
        double forward = dx * sin + dz * cos;
        screenX = centreX + right * scale;
        screenY = centreY - forward * scale;
        depth = forward;
        return true;
    }

    @Override
    public double screenX() {
        return screenX;
    }

    @Override
    public double screenY() {
        return screenY;
    }

    /** Only the order matters here: what is lower on the screen counts as nearer. */
    @Override
    public double depth() {
        return depth;
    }

    @Override
    public double pixelsPerUnit() {
        return scale;
    }
}
