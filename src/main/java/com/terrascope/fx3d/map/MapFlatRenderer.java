package com.terrascope.fx3d.map;

import com.terrascope.fx3d.kit.FlatProjection;
import com.terrascope.fx3d.kit.FlatSurface;
import com.terrascope.fx3d.kit.LabelFont;
import com.terrascope.fx3d.kit.LabelPlanner;
import com.terrascope.fx3d.kit.LabelRequest;
import com.terrascope.fx3d.kit.OrbitCamera;
import com.terrascope.fx3d.kit.PointerTracker;
import com.terrascope.model.capture.ProtocolFamily;
import javafx.scene.Node;
import javafx.scene.layout.Region;

import java.util.List;

/**
 * Draws a map from straight above on a canvas, for computers without 3D. The camera's yaw turns
 * the map, its distance zooms it and its pivot is the middle of the view; its pitch has no
 * meaning here.
 */
public final class MapFlatRenderer implements MapRenderer, PointerTracker.Listener {

    /** Share of the shorter side of the view that the map fills in the overview. */
    private static final double FILL = 0.92;
    /** The pointer selects a node from this many pixels beside it. */
    private static final double REACH_PIXELS = 4;

    private final OrbitCamera camera;
    private final MapFlatDrawing drawing;
    private final LabelFont font = new LabelFont();
    private final LabelPlanner planner = new LabelPlanner(font);
    private final FlatProjection projection = new FlatProjection();
    private final FlatSurface surface;
    private final PointerTracker tracker;

    private MapPointer pointer;
    private MapPicture picture = MapPicture.empty();
    private MapNode selected;
    private MapNode hovered;
    private List<LabelRequest> labels = List.of();

    private double[] pulsePositions = new double[0];
    private ProtocolFamily[] pulseFamilies = new ProtocolFamily[0];
    private int pulses;
    private double beaconX;
    private double beaconZ;
    private double beaconRadius;
    private double beaconStrength;

    public MapFlatRenderer(OrbitCamera camera, boolean highContrast) {
        this.camera = camera;
        this.drawing = new MapFlatDrawing(highContrast);
        this.surface = new FlatSurface(font, this::resized);
        this.tracker = new PointerTracker(surface, this);
    }

    @Override
    public Region content() {
        return surface;
    }

    @Override
    public void setRenderScale(double scale) {
        surface.setRenderScale(scale);
    }

    @Override
    public void dispose() {
        tracker.close();
        pointer = null;
        picture = MapPicture.empty();
        labels = List.of();
        selected = null;
        hovered = null;
        pulses = 0;
    }

    @Override
    public void listen(MapPointer listener) {
        pointer = listener;
    }

    @Override
    public void setPointerEnabled(boolean enabled) {
        surface.setMouseTransparent(!enabled);
    }

    @Override
    public void show(MapPicture next) {
        picture = next;
        paintStill();
    }

    @Override
    public void select(MapNode node) {
        selected = node;
        paintStill();
    }

    @Override
    public void hover(MapNode node) {
        hovered = node;
        paintStill();
    }

    @Override
    public void label(List<LabelRequest> requests) {
        labels = List.copyOf(requests);
        paintStill();
    }

    @Override
    public void pulses(double[] positions, ProtocolFamily[] families, int count) {
        pulsePositions = positions;
        pulseFamilies = families;
        pulses = count;
        paintMoving();
    }

    @Override
    public void beacon(double x, double z, double radius, double strength) {
        beaconX = x;
        beaconZ = z;
        beaconRadius = radius;
        beaconStrength = strength;
        paintMoving();
    }

    @Override
    public void cameraMoved() {
        if (width() <= 0 || height() <= 0) {
            return;
        }
        OrbitCamera.Pose pose = camera.pose();
        double overview = MapScene.overviewDistance(picture.extent(), width(), height());
        double pixelsPerUnit = Math.min(width(), height()) / 2 * FILL
                / MapScene.shownExtent(picture.extent()) * overview / pose.distance();
        projection.update(pose.yaw(), pose.pivotX(), pose.pivotZ(), pixelsPerUnit, width() / 2, height() / 2);
        paintStill();
        paintMoving();
    }

    @Override
    public double width() {
        return surface.getWidth();
    }

    @Override
    public double height() {
        return surface.getHeight();
    }

    @Override
    public void rests(double x, double y, Node picked) {
        if (pointer != null) {
            pointer.hovered(nodeAt(x, y));
        }
    }

    @Override
    public void left() {
        if (pointer != null) {
            pointer.hovered(null);
        }
    }

    @Override
    public void clicked(double x, double y, Node picked, int clicks) {
        if (pointer != null) {
            pointer.clicked(nodeAt(x, y), clicks);
        }
    }

    @Override
    public void dragged(double right, double down) {
        if (pointer != null) {
            pointer.dragged(right, down);
        }
    }

    @Override
    public boolean scrolled(double notches) {
        return pointer != null && pointer.scrolled(notches);
    }

    /** The node whose mark is nearest to a pixel and within reach of it, or null. */
    String nodeAt(double x, double y) {
        String nearest = null;
        double nearestDistance = Double.MAX_VALUE;
        for (MapNode node : picture.nodes()) {
            projection.project(node.x(), 0, node.z());
            double distance = Math.hypot(projection.screenX() - x, projection.screenY() - y);
            double reach = MapFlatDrawing.pixelRadius(node, projection.pixelsPerUnit()) + REACH_PIXELS;
            if (distance <= reach && distance < nearestDistance) {
                nearest = node.id();
                nearestDistance = distance;
            }
        }
        return nearest;
    }

    private void resized() {
        if (pointer != null) {
            pointer.resized(width(), height());
        } else {
            cameraMoved();
        }
    }

    private void paintStill() {
        if (width() <= 0 || height() <= 0) {
            return;
        }
        int budget = LabelPlanner.budgetFor(width(), height());
        surface.paintStill(painter -> drawing.still(painter, projection, picture, selected, hovered,
                planner.plan(labels, projection, width(), height(), budget)));
    }

    private void paintMoving() {
        if (width() <= 0 || height() <= 0) {
            return;
        }
        surface.paintMoving(painter -> drawing.moving(painter, projection,
                pulsePositions, pulseFamilies, pulses, beaconX, beaconZ, beaconRadius, beaconStrength));
    }
}
