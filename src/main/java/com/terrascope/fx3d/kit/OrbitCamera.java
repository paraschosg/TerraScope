package com.terrascope.fx3d.kit;

import javafx.animation.Interpolator;
import javafx.scene.PerspectiveCamera;
import javafx.scene.transform.Rotate;
import javafx.scene.transform.Translate;

/**
 * A camera that looks at a pivot from a distance, a yaw and a pitch.
 *
 * <pre>
 *   camera.transforms = [ Translate(pivot), Rotate(yaw, Y), Rotate(pitch, X), Translate(shift, -distance) ]
 * </pre>
 *
 * The eye of a {@link PerspectiveCamera} with a fixed eye sits at its origin and looks along +z,
 * so the chain puts it at {@code pivot + Ry(yaw) * Rx(pitch) * (0, 0, -distance)}. A negative
 * pitch lifts the camera above the ground, because +y points down.
 *
 * <p>The camera has no timer. Its owner calls {@link #advance} once per frame; a move that was
 * asked for with a duration then glides, and everything else applies at once.
 *
 * <p>The JavaFX camera node is made on the first call to {@link #camera()}, so a 2D view can use
 * the same poses without constructing a 3D node.
 */
public final class OrbitCamera {

    /** Degrees, vertical. */
    public static final double FIELD_OF_VIEW = 35;
    /** One notch of the mouse wheel changes the distance by this factor. */
    public static final double ZOOM_PER_NOTCH = 0.88;

    /** Where the camera is. Angles in degrees. */
    public record Pose(double yaw, double pitch, double distance, double pivotX, double pivotY, double pivotZ) {
    }

    private static final Interpolator EASE = Interpolator.SPLINE(0.2, 0.0, 0.0, 1.0);

    private PerspectiveCamera camera;
    private double nearClip = 1;
    private double farClip = 20_000;
    private final Translate pivot = new Translate();
    private final Rotate yaw = new Rotate(0, Rotate.Y_AXIS);
    private final Rotate pitch = new Rotate(0, Rotate.X_AXIS);
    private final Translate dolly = new Translate();

    private double minPitch = -89;
    private double maxPitch = 89;
    private double minDistance = 1;
    private double maxDistance = 100_000;

    private Pose glideFrom;
    private Pose glideTo;
    private double glideSeconds;
    private double glideElapsed;

    public OrbitCamera(double yawDegrees, double pitchDegrees, double distance) {
        apply(new Pose(yawDegrees, pitchDegrees, distance, 0, 0, 0));
    }

    /** The camera node, made on the first call. */
    public PerspectiveCamera camera() {
        if (camera == null) {
            camera = new PerspectiveCamera(true);
            camera.setFieldOfView(FIELD_OF_VIEW);
            camera.setNearClip(nearClip);
            camera.setFarClip(farClip);
            camera.getTransforms().setAll(pivot, yaw, pitch, dolly);
        }
        return camera;
    }

    /** Distances from the eye between which things are drawn. */
    public void setClip(double near, double far) {
        nearClip = near;
        farClip = far;
        if (camera != null) {
            camera.setNearClip(near);
            camera.setFarClip(far);
        }
    }

    public Pose pose() {
        return new Pose(yaw.getAngle(), pitch.getAngle(), -dolly.getZ(), pivot.getX(), pivot.getY(), pivot.getZ());
    }

    public double yaw() {
        return yaw.getAngle();
    }

    public double pitch() {
        return pitch.getAngle();
    }

    public double distance() {
        return -dolly.getZ();
    }

    /** Limits for {@link #orbit} and every later move; the current pitch is clamped at once. */
    public void setPitchLimits(double lowest, double highest) {
        minPitch = Math.min(lowest, highest);
        maxPitch = Math.max(lowest, highest);
        pitch.setAngle(Math.clamp(pitch.getAngle(), minPitch, maxPitch));
    }

    /** Limits for {@link #zoom} and every later move; the current distance is clamped at once. */
    public void setDistanceLimits(double nearest, double farthest) {
        minDistance = Math.min(nearest, farthest);
        maxDistance = Math.max(nearest, farthest);
        dolly.setZ(-Math.clamp(distance(), minDistance, maxDistance));
    }

    /** Turns the camera around the pivot at once and ends a glide. */
    public void orbit(double yawDelta, double pitchDelta) {
        endGlide();
        yaw.setAngle(normalised(yaw.getAngle() + yawDelta));
        pitch.setAngle(Math.clamp(pitch.getAngle() + pitchDelta, minPitch, maxPitch));
    }

    /**
     * Moves the camera along its view axis at once and ends a glide.
     *
     * @param notches positive = closer; one notch is one step of the mouse wheel
     */
    public void zoom(double notches) {
        endGlide();
        if (Double.isNaN(notches)) {
            return;
        }
        double factor = Math.pow(ZOOM_PER_NOTCH, Math.clamp(notches, -50.0, 50.0));
        dolly.setZ(-Math.clamp(distance() * factor, minDistance, maxDistance));
    }

    /**
     * Moves the camera to a pose.
     *
     * @param seconds duration of the glide; 0 or less cuts
     */
    public void moveTo(Pose target, double seconds) {
        Pose clamped = new Pose(
                normalised(target.yaw()),
                Math.clamp(target.pitch(), minPitch, maxPitch),
                Math.clamp(target.distance(), minDistance, maxDistance),
                target.pivotX(), target.pivotY(), target.pivotZ());
        if (!(seconds > 0)) {
            endGlide();
            apply(clamped);
            return;
        }
        glideFrom = pose();
        glideTo = clamped;
        glideSeconds = seconds;
        glideElapsed = 0;
    }

    public boolean gliding() {
        return glideTo != null;
    }

    /** Where the camera is going, or where it is when it does not glide. */
    public Pose destination() {
        return glideTo != null ? glideTo : pose();
    }

    /**
     * Advances a glide.
     *
     * @return true when the camera moved
     */
    public boolean advance(double seconds) {
        if (glideTo == null || !(seconds > 0)) {
            return false;
        }
        glideElapsed += seconds;
        double fraction = Math.min(1, glideElapsed / glideSeconds);
        double eased = EASE.interpolate(0.0, 1.0, fraction);
        double turn = shortestTurn(glideFrom.yaw(), glideTo.yaw());
        apply(new Pose(
                normalised(glideFrom.yaw() + turn * eased),
                mix(glideFrom.pitch(), glideTo.pitch(), eased),
                mix(glideFrom.distance(), glideTo.distance(), eased),
                mix(glideFrom.pivotX(), glideTo.pivotX(), eased),
                mix(glideFrom.pivotY(), glideTo.pivotY(), eased),
                mix(glideFrom.pivotZ(), glideTo.pivotZ(), eased)));
        if (fraction >= 1) {
            Pose reached = glideTo;
            endGlide();
            apply(reached);
        }
        return true;
    }

    /**
     * Shifts the picture without turning the camera: the camera moves sideways in its own plane.
     *
     * @param right world units at the depth of the pivot; positive moves the picture left
     * @param down  positive moves the picture up
     */
    public void setShift(double right, double down) {
        dolly.setX(right);
        dolly.setY(down);
    }

    /** The distance at which a ball of this radius around the pivot fills the view. */
    public static double distanceToFit(double radius, double width, double height) {
        double half = Math.toRadians(FIELD_OF_VIEW / 2);
        double vertical = radius / Math.sin(half);
        if (!(width > 0) || !(height > 0)) {
            return vertical;
        }
        double horizontal = radius / Math.sin(Math.atan(Math.tan(half) * width / height));
        return Math.max(vertical, horizontal);
    }

    /** Pixels that one world unit covers at the pivot, in a view of this height. */
    public double pixelsPerUnit(double viewHeight) {
        return viewHeight / 2 / Math.tan(Math.toRadians(FIELD_OF_VIEW / 2)) / distance();
    }

    private void apply(Pose pose) {
        yaw.setAngle(pose.yaw());
        pitch.setAngle(pose.pitch());
        dolly.setZ(-pose.distance());
        pivot.setX(pose.pivotX());
        pivot.setY(pose.pivotY());
        pivot.setZ(pose.pivotZ());
    }

    private void endGlide() {
        glideFrom = null;
        glideTo = null;
    }

    private static double normalised(double degrees) {
        double turned = degrees % 360;
        return turned < 0 ? turned + 360 : turned;
    }

    private static double shortestTurn(double from, double to) {
        double turn = (to - from) % 360;
        if (turn > 180) {
            return turn - 360;
        }
        if (turn < -180) {
            return turn + 360;
        }
        return turn;
    }

    private static double mix(double from, double to, double fraction) {
        return from + (to - from) * fraction;
    }
}
