package com.terrascope.fx3d.kit;

import javafx.scene.shape.TriangleMesh;
import javafx.scene.shape.VertexFormat;

import java.util.Arrays;

/**
 * Flat meshes that lie on the ground (the plane y = 0) and face up, towards -y.
 *
 * <p>Angles are radians measured from +x towards +z. A triangle faces the viewer when its
 * right-hand normal points at the viewer; every triangle made here has its normal along -y.
 */
public final class Meshes {

    private Meshes() {
    }

    /** A ring around the origin. Texture: u runs once around, v from the inner to the outer edge. */
    public static TriangleMesh annulus(double inner, double outer, int pieces) {
        return sector(inner, outer, 0, 2 * Math.PI, pieces);
    }

    /**
     * The part of a ring between two angles. Texture: u = 0 at {@code fromAngle} and 1 at
     * {@code toAngle}, v = 0 at the inner and 1 at the outer edge.
     */
    public static TriangleMesh sector(double inner, double outer, double fromAngle, double toAngle, int pieces) {
        if (pieces < 1) {
            throw new IllegalArgumentException("A sector has at least 1 piece, not " + pieces);
        }
        float[] points = new float[(pieces + 1) * 6];
        float[] texture = new float[(pieces + 1) * 4];
        for (int i = 0; i <= pieces; i++) {
            double t = i / (double) pieces;
            double angle = fromAngle + (toAngle - fromAngle) * t;
            double cos = Math.cos(angle);
            double sin = Math.sin(angle);
            int p = i * 6;
            points[p] = (float) (inner * cos);
            points[p + 2] = (float) (inner * sin);
            points[p + 3] = (float) (outer * cos);
            points[p + 5] = (float) (outer * sin);
            int q = i * 4;
            texture[q] = (float) t;
            texture[q + 1] = 0;
            texture[q + 2] = (float) t;
            texture[q + 3] = 1;
        }
        boolean forwards = toAngle >= fromAngle;
        int[] faces = new int[pieces * 12];
        int f = 0;
        for (int i = 0; i < pieces; i++) {
            int inner0 = 2 * i;
            int outer0 = inner0 + 1;
            int inner1 = inner0 + 2;
            int outer1 = inner0 + 3;
            if (forwards) {
                f = face(faces, f, inner0, outer0, inner1);
                f = face(faces, f, inner1, outer0, outer1);
            } else {
                f = face(faces, f, inner0, inner1, outer0);
                f = face(faces, f, inner1, outer1, outer0);
            }
        }
        return mesh(points, texture, faces);
    }

    /**
     * Many rings in one mesh, one draw call: ring i lies around ({@code x[i]}, {@code z[i]}) with
     * the given outer radius and a band of {@code band[i]} of that radius.
     *
     * @param lift height above the ground, so that the rings do not fight with other decals
     */
    public static TriangleMesh rings(double[] x, double[] z, double[] outer, double[] band, int pieces, double lift) {
        int count = x.length;
        int pointsPerRing = pieces * 2;
        float[] points = new float[count * pointsPerRing * 3];
        int[] faces = new int[count * pieces * 12];
        int p = 0;
        int f = 0;
        for (int ring = 0; ring < count; ring++) {
            double outerRadius = outer[ring];
            double innerRadius = outerRadius * (1 - band[ring]);
            int base = ring * pointsPerRing;
            for (int i = 0; i < pieces; i++) {
                double angle = 2 * Math.PI * i / pieces;
                double cos = Math.cos(angle);
                double sin = Math.sin(angle);
                points[p++] = (float) (x[ring] + innerRadius * cos);
                points[p++] = (float) -lift;
                points[p++] = (float) (z[ring] + innerRadius * sin);
                points[p++] = (float) (x[ring] + outerRadius * cos);
                points[p++] = (float) -lift;
                points[p++] = (float) (z[ring] + outerRadius * sin);
            }
            for (int i = 0; i < pieces; i++) {
                int inner0 = base + 2 * i;
                int outer0 = inner0 + 1;
                int inner1 = base + 2 * ((i + 1) % pieces);
                int outer1 = inner1 + 1;
                f = face(faces, f, inner0, 0, outer0, 0, inner1, 0);
                f = face(faces, f, inner1, 0, outer0, 0, outer1, 0);
            }
        }
        return mesh(points, new float[] {0.5f, 0.5f}, faces);
    }

    /**
     * Many squares in one mesh: square i is centred on ({@code x[i]}, {@code z[i]}) with half side
     * {@code half[i]}. All squares show the whole texture, so one radial texture makes every
     * contact shadow.
     */
    public static TriangleMesh groundQuads(double[] x, double[] z, double[] half) {
        int count = x.length;
        float[] points = new float[count * 12];
        int[] faces = new int[count * 12];
        int f = 0;
        for (int i = 0; i < count; i++) {
            float h = (float) half[i];
            float cx = (float) x[i];
            float cz = (float) z[i];
            int p = i * 12;
            points[p] = cx - h;
            points[p + 2] = cz - h;
            points[p + 3] = cx + h;
            points[p + 5] = cz - h;
            points[p + 6] = cx + h;
            points[p + 8] = cz + h;
            points[p + 9] = cx - h;
            points[p + 11] = cz + h;
            int base = i * 4;
            f = face(faces, f, base, 0, base + 1, 1, base + 3, 3);
            f = face(faces, f, base + 1, 1, base + 2, 2, base + 3, 3);
        }
        return mesh(points, new float[] {0, 0, 1, 0, 1, 1, 0, 1}, faces);
    }

    /** Triangles of a mesh. */
    public static int triangles(TriangleMesh mesh) {
        return mesh.getFaces().size() / mesh.getFaceElementSize();
    }

    private static TriangleMesh mesh(float[] points, float[] texture, int[] faces) {
        TriangleMesh mesh = new TriangleMesh(VertexFormat.POINT_TEXCOORD);
        mesh.getPoints().setAll(points);
        mesh.getTexCoords().setAll(texture);
        mesh.getFaces().setAll(faces);
        int[] smoothing = new int[faces.length / 6];
        Arrays.fill(smoothing, 1);
        mesh.getFaceSmoothingGroups().setAll(smoothing);
        return mesh;
    }

    private static int face(int[] faces, int f, int p0, int p1, int p2) {
        return face(faces, f, p0, p0, p1, p1, p2, p2);
    }

    private static int face(int[] faces, int f, int p0, int t0, int p1, int t1, int p2, int t2) {
        faces[f++] = p0;
        faces[f++] = t0;
        faces[f++] = p1;
        faces[f++] = t1;
        faces[f++] = p2;
        faces[f++] = t2;
        return f;
    }
}
