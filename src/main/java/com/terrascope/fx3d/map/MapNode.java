package com.terrascope.fx3d.map;

import com.terrascope.model.topology.NodeRole;
import com.terrascope.model.topology.NodeStatus;
import javafx.scene.paint.Color;

import java.util.Objects;

/**
 * A node with its place on the map. World units; the ground is the plane y = 0 and +y points
 * down, so a node floats at y = -{@code height}.
 *
 * @param id     identity for selection, pulses and handlers
 * @param label  what the label says; for this computer the map says "You" instead
 * @param detail second part of the label of a hovered, selected or noted node; may be empty
 * @param radius radius of the sphere, or half the side of the box of this computer
 * @param noted  true = always carries its label with its detail
 * @param look   own colour and shape instead of those of its role and state; null for the
 *               standard look (every map but the signal map)
 */
public record MapNode(
        String id,
        String label,
        String detail,
        NodeRole role,
        NodeStatus status,
        double x,
        double z,
        double height,
        double radius,
        boolean noted,
        Look look) {

    /** The shape cue of a node with its own look. */
    public enum Marker {
        /** A sphere: the standard host. */
        DISC,
        /** A three-sided prism; flat: a triangle. */
        TRIANGLE,
        /** A sphere with a hollow ring on the ground; flat: a disc inside a ring. */
        RING
    }

    /** A node's own colour and shape cue. */
    public record Look(Color ink, Marker marker) {
        public Look {
            Objects.requireNonNull(ink, "ink");
            Objects.requireNonNull(marker, "marker");
        }
    }

    /** With the standard look of its role and state. */
    public MapNode(String id, String label, String detail, NodeRole role, NodeStatus status, double x, double z,
                   double height, double radius, boolean noted) {
        this(id, label, detail, role, status, x, z, height, radius, noted, null);
    }

    public MapNode {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(status, "status");
        label = label == null ? "" : label;
        detail = detail == null ? "" : detail;
    }

    /** Radius of the gateway sphere. */
    public static final double GATEWAY_RADIUS = 16;
    /** Radius of a group hub. */
    public static final double HUB_RADIUS = 9;
    /** Half the side of the box of this computer. */
    public static final double THIS_COMPUTER_HALF = 8;
    /** Radius of a host without weight. */
    public static final double HOST_RADIUS = 5;
    /** What full weight adds to the radius of a host. */
    public static final double HOST_RADIUS_RANGE = 6;
    /** A host that is offline or of unknown state is drawn at this share of its radius. */
    public static final double DIMMED = 0.6;

    /** The radius a host of this weight has. */
    public static double hostRadius(double weight) {
        double share = Double.isNaN(weight) ? 0 : Math.clamp(weight, 0.0, 1.0);
        return HOST_RADIUS + HOST_RADIUS_RANGE * share;
    }

    /** The radius a node of this role has; a host gets it from its weight. */
    public static double radiusOf(NodeRole role, double weight) {
        return switch (role) {
            case GATEWAY -> GATEWAY_RADIUS;
            case GROUP -> HUB_RADIUS;
            case THIS_COMPUTER -> THIS_COMPUTER_HALF;
            case HOST -> hostRadius(weight);
        };
    }

    /** True for a host that is offline or of unknown state. */
    public boolean dimmed() {
        return role == NodeRole.HOST && (status == NodeStatus.OFFLINE || status == NodeStatus.UNKNOWN);
    }

    /** True for a host this account has not seen before. */
    public boolean fresh() {
        return role == NodeRole.HOST && status == NodeStatus.NEW;
    }

    /** The radius the node is drawn with. */
    public double drawnRadius() {
        return dimmed() ? radius * DIMMED : radius;
    }

    /** The shape cue: {@link Marker#DISC} unless the node has its own look. */
    public Marker marker() {
        return look == null ? Marker.DISC : look.marker();
    }

    /** True for the nodes whose label is always on: gateway, this computer and hubs. */
    public boolean key() {
        return role != NodeRole.HOST;
    }
}
