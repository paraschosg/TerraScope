package com.terrascope.fx3d.kit;

import javafx.scene.PerspectiveCamera;
import javafx.scene.transform.NonInvertibleTransformException;
import javafx.scene.transform.Transform;

/**
 * What a {@link PerspectiveCamera} with a fixed eye does, as plain arithmetic: world to camera
 * space with the inverse camera matrix, then the pinhole formula. Agrees with
 * {@code Node.localToScene(point, true)} of a node in the sub scene.
 *
 * <p>Call {@link #update} after the camera or the size of the view changed.
 */
public final class PinholeProjection implements Projection {

    private double m00;
    private double m01;
    private double m02;
    private double m03;
    private double m10;
    private double m11;
    private double m12;
    private double m13;
    private double m20;
    private double m21;
    private double m22;
    private double m23;
    private double focal = 1;
    private double centreX;
    private double centreY;
    private double near = 0.1;

    private double screenX;
    private double screenY;
    private double depth;
    private double pixelsPerUnit;

    /**
     * @param width  of the view in logical pixels, not multiplied by any render scale
     * @param height of the view in logical pixels
     */
    public void update(PerspectiveCamera camera, double width, double height) {
        Transform worldToCamera;
        try {
            worldToCamera = camera.getLocalToSceneTransform().createInverse();
        } catch (NonInvertibleTransformException e) {
            throw new IllegalStateException("The camera transform of an orbit camera is always invertible", e);
        }
        m00 = worldToCamera.getMxx();
        m01 = worldToCamera.getMxy();
        m02 = worldToCamera.getMxz();
        m03 = worldToCamera.getTx();
        m10 = worldToCamera.getMyx();
        m11 = worldToCamera.getMyy();
        m12 = worldToCamera.getMyz();
        m13 = worldToCamera.getTy();
        m20 = worldToCamera.getMzx();
        m21 = worldToCamera.getMzy();
        m22 = worldToCamera.getMzz();
        m23 = worldToCamera.getTz();
        double halfField = Math.toRadians(camera.getFieldOfView() / 2);
        double span = camera.isVerticalFieldOfView() ? height : width;
        focal = span / 2 / Math.tan(halfField);
        centreX = width / 2;
        centreY = height / 2;
        near = camera.getNearClip();
    }

    @Override
    public boolean project(double x, double y, double z) {
        double zc = m20 * x + m21 * y + m22 * z + m23;
        if (zc <= near) {
            return false;
        }
        double xc = m00 * x + m01 * y + m02 * z + m03;
        double yc = m10 * x + m11 * y + m12 * z + m13;
        pixelsPerUnit = focal / zc;
        screenX = centreX + xc * pixelsPerUnit;
        screenY = centreY + yc * pixelsPerUnit;
        depth = zc;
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

    @Override
    public double depth() {
        return depth;
    }

    @Override
    public double pixelsPerUnit() {
        return pixelsPerUnit;
    }
}
