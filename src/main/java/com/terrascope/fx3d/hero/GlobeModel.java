package com.terrascope.fx3d.hero;

import com.terrascope.fx3d.kit.ScenePalette;
import javafx.scene.paint.Color;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The geometry of the sign-in globe (docs/DESIGN.md §G, Sign-in hero): a globe of radius
 * {@value #RADIUS} tilted {@value #TILT_DEGREES} degrees with a graticule every
 * {@value #GRATICULE_DEGREES} degrees, {@value #HOSTS} hosts on its surface joined by lifted
 * arcs, and {@value #SATELLITES} satellites on three tilted orbits. The same seed always gives
 * the same globe; where everything is follows from the time alone.
 *
 * <p>Globe-local points turn with the globe: world = Rz(tilt) * Ry(spin) * local. A point of an
 * orbit lies in the orbit's plane: world = Rz(orbit tilt z) * Rx(orbit tilt x - 90) * (r cos a, 0, r sin a).
 * The rotations are those of {@link javafx.scene.transform.Rotate}, so the 2D view draws exactly
 * what the 3D view shows.
 */
public final class GlobeModel {

    public static final double RADIUS = 170;
    public static final double TILT_DEGREES = 23.4;
    public static final double GRATICULE_DEGREES = 15;
    public static final double SPIN_DEGREES_PER_SECOND = 6;
    public static final int HOSTS = 16;
    public static final int SATELLITES = 7;
    public static final double CORE_RADIUS = RADIUS - 2.5;
    /** Segments of a meridian from pole to pole and of a full parallel. */
    public static final int MERIDIAN_PIECES = 48;
    public static final int PARALLEL_PIECES = 72;
    public static final int ARC_PIECES = 24;
    public static final int ORBIT_PIECES = 120;

    private static final double[] ORBIT_RADII = {RADIUS * 1.38, RADIUS * 1.62, RADIUS * 1.9};
    private static final double[] ORBIT_TILT_X = {68, 52, 40};
    private static final double[] ORBIT_TILT_Z = {12, -24, 38};

    /** A host on the surface, in globe-local coordinates. */
    public record Host(double x, double y, double z, double radius, Color colour) {
    }

    /** A lifted arc between two hosts, as globe-local points. */
    public record Arc(double[] points, Color colour) {
    }

    /** A satellite: its orbit, where it starts and how fast it goes (radians per second). */
    public record Satellite(int orbit, double phase, double speed, double radius, Color colour) {
    }

    private final List<Host> hosts = new ArrayList<>();
    private final List<Arc> arcs = new ArrayList<>();
    private final List<Satellite> satellites = new ArrayList<>();

    public GlobeModel(long seed) {
        Random random = new Random(seed);
        Color[] hostColours = {ScenePalette.HOST_ONLINE, ScenePalette.ACCENT_MARK, ScenePalette.GATEWAY,
            ScenePalette.HOST_NEW, ScenePalette.THIS_COMPUTER};
        double[][] where = new double[HOSTS][];
        for (int i = 0; i < HOSTS; i++) {
            double latitude = Math.toRadians(random.nextDouble() * 130 - 65);
            double longitude = Math.toRadians(random.nextDouble() * 360);
            where[i] = onSphere(RADIUS, latitude, longitude);
            hosts.add(new Host(where[i][0], where[i][1], where[i][2], 3.2 + random.nextDouble() * 2.6,
                    hostColours[i % hostColours.length]));
        }
        Color[] arcColours = {ScenePalette.ACCENT_MARK, ScenePalette.HOST_ONLINE, ScenePalette.GATEWAY};
        for (int i = 0; i < HOSTS; i++) {
            int j = (i + 1 + random.nextInt(HOSTS - 1)) % HOSTS;
            double angle = Math.toDegrees(angleBetween(where[i], where[j]));
            if (angle > 120 || angle < 12) {
                continue;
            }
            arcs.add(new Arc(arc(where[i], where[j]), arcColours[i % arcColours.length]));
        }
        Color[] satelliteColours = {ScenePalette.ACCENT_MARK, ScenePalette.HOST_ONLINE, ScenePalette.GATEWAY,
            ScenePalette.THIS_COMPUTER, ScenePalette.HOST_NEW, ScenePalette.HOST_ONLINE, ScenePalette.ACCENT_MARK};
        for (int k = 0; k < SATELLITES; k++) {
            int orbit = k % 3;
            double speed = (0.10 + random.nextDouble() * 0.12) * (orbit == 1 ? -1 : 1);
            satellites.add(new Satellite(orbit, random.nextDouble() * 2 * Math.PI, speed,
                    6 + random.nextInt(4), satelliteColours[k]));
        }
    }

    public List<Host> hosts() {
        return List.copyOf(hosts);
    }

    public List<Arc> arcs() {
        return List.copyOf(arcs);
    }

    public List<Satellite> satellites() {
        return List.copyOf(satellites);
    }

    public static int orbits() {
        return ORBIT_RADII.length;
    }

    public static double orbitRadius(int orbit) {
        return ORBIT_RADII[orbit];
    }

    public static double orbitTiltX(int orbit) {
        return ORBIT_TILT_X[orbit];
    }

    public static double orbitTiltZ(int orbit) {
        return ORBIT_TILT_Z[orbit];
    }

    /** The turn of the globe about its own axis at this time, degrees. */
    public static double spin(double time) {
        return time * SPIN_DEGREES_PER_SECOND % 360;
    }

    /** The angle of a satellite on its orbit at this time, radians. */
    public static double satelliteAngle(Satellite satellite, double time) {
        return satellite.phase() + time * satellite.speed();
    }

    /** A point of the globe's surface; +y points down, so the north pole is at -y. */
    public static double[] onSphere(double radius, double latitude, double longitude) {
        return new double[] {
            radius * Math.cos(latitude) * Math.cos(longitude),
            -radius * Math.sin(latitude),
            radius * Math.cos(latitude) * Math.sin(longitude)};
    }

    /** Globe-local to world at this spin. */
    public static void globeToWorld(double x, double y, double z, double spinDegrees, double[] out) {
        double spin = Math.toRadians(spinDegrees);
        double x1 = x * Math.cos(spin) + z * Math.sin(spin);
        double z1 = -x * Math.sin(spin) + z * Math.cos(spin);
        rotateZ(x1, y, z1, Math.toRadians(TILT_DEGREES), out);
    }

    /** A point of an orbit at an angle, in the world. */
    public static void orbitToWorld(int orbit, double angle, double[] out) {
        double radius = ORBIT_RADII[orbit];
        double x = radius * Math.cos(angle);
        double z = radius * Math.sin(angle);
        double tilt = Math.toRadians(ORBIT_TILT_X[orbit] - 90);
        double y1 = -z * Math.sin(tilt);
        double z1 = z * Math.cos(tilt);
        rotateZ(x, y1, z1, Math.toRadians(ORBIT_TILT_Z[orbit]), out);
    }

    private static void rotateZ(double x, double y, double z, double angle, double[] out) {
        out[0] = x * Math.cos(angle) - y * Math.sin(angle);
        out[1] = x * Math.sin(angle) + y * Math.cos(angle);
        out[2] = z;
    }

    private static double angleBetween(double[] a, double[] b) {
        double dot = a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
        double lengths = Math.sqrt((a[0] * a[0] + a[1] * a[1] + a[2] * a[2]) * (b[0] * b[0] + b[1] * b[1] + b[2] * b[2]));
        return Math.acos(Math.clamp(dot / lengths, -1.0, 1.0));
    }

    /** A great-circle arc from a to b, lifted off the surface in the middle like a flight path. */
    private static double[] arc(double[] a, double[] b) {
        double omega = angleBetween(a, b);
        double lift = RADIUS * 0.10 * (omega / Math.PI * 3);
        double[] points = new double[(ARC_PIECES + 1) * 3];
        for (int s = 0; s <= ARC_PIECES; s++) {
            double t = s / (double) ARC_PIECES;
            double k0 = Math.sin((1 - t) * omega) / Math.sin(omega);
            double k1 = Math.sin(t * omega) / Math.sin(omega);
            double x = a[0] * k0 + b[0] * k1;
            double y = a[1] * k0 + b[1] * k1;
            double z = a[2] * k0 + b[2] * k1;
            double length = Math.sqrt(x * x + y * y + z * z);
            double radius = RADIUS + lift * Math.sin(Math.PI * t);
            points[3 * s] = x / length * radius;
            points[3 * s + 1] = y / length * radius;
            points[3 * s + 2] = z / length * radius;
        }
        return points;
    }
}
