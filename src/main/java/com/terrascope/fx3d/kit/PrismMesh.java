package com.terrascope.fx3d.kit;

import javafx.scene.shape.TriangleMesh;
import javafx.scene.shape.VertexFormat;

import java.util.Arrays;

/**
 * Builds many straight segments as one mesh: every segment is a thin open prism. Links, stems,
 * graticule lines, arcs and orbit tubes are drawn this way, in one draw call each.
 *
 * <p>A segment's colour is an index into a colour strip (see {@link Materials#unlitStrip}), so
 * segments of different colours still share one material.
 *
 * <p>Orientation of a segment from A to B: with d the unit vector from A to B, u = d x h and
 * w = u x d, where h is the world axis least aligned with d. The rim of the prism is
 * {@code radius * (cos(phi) * u + sin(phi) * w)} around both ends. Triangles are wound so that
 * their right-hand normal points away from the axis.
 */
public final class PrismMesh {

    private static final double SHORTEST_SEGMENT = 1e-9;

    private final int sides;
    private final int colours;
    private float[] points = new float[1024];
    private int[] faces = new int[2048];
    private int pointCount;
    private int faceCount;
    private int segments;
    private final double[] basis = new double[6];

    /**
     * @param sides   faces around a segment, at least 3
     * @param colours length of the colour strip the segments index into, at least 1
     */
    public PrismMesh(int sides, int colours) {
        if (sides < 3) {
            throw new IllegalArgumentException("A prism has at least 3 sides, not " + sides);
        }
        if (colours < 1) {
            throw new IllegalArgumentException("The colour strip has at least 1 colour, not " + colours);
        }
        this.sides = sides;
        this.colours = colours;
    }

    /** Segments added so far; segments shorter than a billionth of a unit are left out. */
    public int segments() {
        return segments;
    }

    public int trianglesPerSegment() {
        return sides * 2;
    }

    /** Adds the segment from A to B. */
    public PrismMesh add(double ax, double ay, double az, double bx, double by, double bz,
                         double radius, int colour) {
        double dx = bx - ax;
        double dy = by - ay;
        double dz = bz - az;
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (!(length >= SHORTEST_SEGMENT)) {
            return this;
        }
        perpendicularBasis(dx / length, dy / length, dz / length, basis);
        int base = pointCount / 3;
        ensurePoints(sides * 6);
        for (int k = 0; k < sides; k++) {
            double phi = 2 * Math.PI * k / sides;
            double cos = Math.cos(phi);
            double sin = Math.sin(phi);
            double ox = radius * (cos * basis[0] + sin * basis[3]);
            double oy = radius * (cos * basis[1] + sin * basis[4]);
            double oz = radius * (cos * basis[2] + sin * basis[5]);
            points[pointCount++] = (float) (ax + ox);
            points[pointCount++] = (float) (ay + oy);
            points[pointCount++] = (float) (az + oz);
            points[pointCount++] = (float) (bx + ox);
            points[pointCount++] = (float) (by + oy);
            points[pointCount++] = (float) (bz + oz);
        }
        ensureFaces(sides * 12);
        int texture = Math.floorMod(colour, colours);
        for (int k = 0; k < sides; k++) {
            int a0 = base + 2 * k;
            int b0 = a0 + 1;
            int a1 = base + 2 * ((k + 1) % sides);
            int b1 = a1 + 1;
            face(a0, b0, a1, texture);
            face(a1, b0, b1, texture);
        }
        segments++;
        return this;
    }

    /** A closed circle of radius {@code radius} in the ground plane around the origin, as a tube. */
    public PrismMesh addCircle(double radius, int pieces, double tubeRadius, int colour) {
        for (int i = 0; i < pieces; i++) {
            double from = 2 * Math.PI * i / pieces;
            double to = 2 * Math.PI * (i + 1) / pieces;
            add(radius * Math.cos(from), 0, radius * Math.sin(from),
                    radius * Math.cos(to), 0, radius * Math.sin(to), tubeRadius, colour);
        }
        return this;
    }

    public TriangleMesh build() {
        TriangleMesh mesh = new TriangleMesh(VertexFormat.POINT_TEXCOORD);
        mesh.getPoints().setAll(points, 0, pointCount);
        float[] textureCoordinates = new float[colours * 2];
        for (int i = 0; i < colours; i++) {
            textureCoordinates[2 * i] = (i + 0.5f) / colours;
            textureCoordinates[2 * i + 1] = 0.5f;
        }
        mesh.getTexCoords().setAll(textureCoordinates);
        mesh.getFaces().setAll(faces, 0, faceCount);
        int[] smoothing = new int[faceCount / 6];
        Arrays.fill(smoothing, 1);
        mesh.getFaceSmoothingGroups().setAll(smoothing);
        return mesh;
    }

    /**
     * Two unit vectors u and w, both perpendicular to the unit vector d and to each other, with
     * u x d = w.
     *
     * @param out receives u in [0..2] and w in [3..5]
     */
    public static void perpendicularBasis(double dx, double dy, double dz, double[] out) {
        double hx = 0;
        double hy = 1;
        if (Math.abs(dy) >= 0.9) {
            hx = 1;
            hy = 0;
        }
        double ux = dy * 0 - dz * hy;
        double uy = dz * hx - dx * 0;
        double uz = dx * hy - dy * hx;
        double uLength = Math.sqrt(ux * ux + uy * uy + uz * uz);
        ux /= uLength;
        uy /= uLength;
        uz /= uLength;
        double wx = uy * dz - uz * dy;
        double wy = uz * dx - ux * dz;
        double wz = ux * dy - uy * dx;
        double wLength = Math.sqrt(wx * wx + wy * wy + wz * wz);
        out[0] = ux;
        out[1] = uy;
        out[2] = uz;
        out[3] = wx / wLength;
        out[4] = wy / wLength;
        out[5] = wz / wLength;
    }

    private void face(int p0, int p1, int p2, int texture) {
        faces[faceCount++] = p0;
        faces[faceCount++] = texture;
        faces[faceCount++] = p1;
        faces[faceCount++] = texture;
        faces[faceCount++] = p2;
        faces[faceCount++] = texture;
    }

    private void ensurePoints(int more) {
        if (pointCount + more > points.length) {
            points = Arrays.copyOf(points, Math.max(points.length * 2, pointCount + more));
        }
    }

    private void ensureFaces(int more) {
        if (faceCount + more > faces.length) {
            faces = Arrays.copyOf(faces, Math.max(faces.length * 2, faceCount + more));
        }
    }
}
