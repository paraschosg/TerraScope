package com.terrascope.fx3d.map;

import com.terrascope.model.capture.ProtocolFamily;

import java.util.List;

/**
 * A packet pulse: a small mark that travels once along a route. Where it is follows from the
 * time alone.
 */
public final class Pulse {

    /** Radius of the mark. */
    public static final double RADIUS = 2.2;
    /** World units per second. */
    public static final double SPEED = 240;
    /** No pulse is faster over its route than this many seconds. */
    public static final double SHORTEST_SECONDS = 0.5;

    private final double[] corners;
    private final double[] reached;
    private final double length;
    private final double start;
    private final double seconds;
    private final ProtocolFamily family;

    /**
     * @param route at least two nodes
     * @param start scene time at which the pulse leaves the first node
     */
    public Pulse(List<MapNode> route, double start, ProtocolFamily family) {
        if (route.size() < 2) {
            throw new IllegalArgumentException("A pulse needs a route of at least two nodes");
        }
        corners = new double[route.size() * 3];
        reached = new double[route.size()];
        double travelled = 0;
        for (int i = 0; i < route.size(); i++) {
            MapNode node = route.get(i);
            corners[3 * i] = node.x();
            corners[3 * i + 1] = -node.height();
            corners[3 * i + 2] = node.z();
            if (i > 0) {
                travelled += Math.sqrt(
                        square(corners[3 * i] - corners[3 * i - 3])
                                + square(corners[3 * i + 1] - corners[3 * i - 2])
                                + square(corners[3 * i + 2] - corners[3 * i - 1]));
            }
            reached[i] = travelled;
        }
        this.length = travelled;
        this.start = start;
        this.seconds = Math.max(SHORTEST_SECONDS, travelled / SPEED);
        this.family = family;
    }

    public ProtocolFamily family() {
        return family;
    }

    /** True once the pulse has arrived. */
    public boolean over(double time) {
        return time >= start + seconds;
    }

    /**
     * Where the pulse is.
     *
     * @param out receives x, y and z at {@code offset}
     */
    public void locate(double time, double[] out, int offset) {
        double fraction = Math.clamp((time - start) / seconds, 0.0, 1.0);
        double distance = fraction * length;
        int leg = 1;
        while (leg < reached.length - 1 && reached[leg] < distance) {
            leg++;
        }
        double legLength = reached[leg] - reached[leg - 1];
        double along = legLength > 0 ? (distance - reached[leg - 1]) / legLength : 0;
        for (int axis = 0; axis < 3; axis++) {
            double from = corners[3 * (leg - 1) + axis];
            double to = corners[3 * leg + axis];
            out[offset + axis] = from + (to - from) * along;
        }
    }

    private static double square(double value) {
        return value * value;
    }
}
