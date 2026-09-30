package com.terrascope.fx3d.map;

import com.terrascope.fx3d.kit.LabelFont;
import com.terrascope.fx3d.kit.LabelPlanner;
import com.terrascope.fx3d.kit.LabelRequest;
import com.terrascope.fx3d.kit.OrbitCamera;
import com.terrascope.fx3d.kit.PinholeProjection;
import com.terrascope.fx3d.kit.PointerTracker;
import com.terrascope.fx3d.kit.Stage3D;
import com.terrascope.model.capture.ProtocolFamily;
import javafx.scene.Node;
import javafx.scene.layout.Region;

import java.util.List;

/** Draws a map in 3D: the shapes in a sub scene, the labels in an overlay above it. */
public final class Map3DRenderer implements MapRenderer, PointerTracker.Listener {

    private final MapWorld3D shapes = new MapWorld3D();
    private final OrbitCamera camera;
    private final LabelFont font = new LabelFont();
    private final LabelPlanner planner = new LabelPlanner(font);
    private final PinholeProjection projection = new PinholeProjection();
    private final Stage3D stage;
    private final PointerTracker tracker;
    private MapPointer pointer;
    private List<LabelRequest> labels = List.of();

    public Map3DRenderer(OrbitCamera camera) {
        this.camera = camera;
        this.stage = new Stage3D(shapes.world(), camera, font, this::resized);
        this.tracker = new PointerTracker(stage.host().subScene(), this);
    }

    @Override
    public Region content() {
        return stage;
    }

    @Override
    public void setRenderScale(double scale) {
        stage.host().setRenderScale(scale);
    }

    @Override
    public void dispose() {
        tracker.close();
        pointer = null;
        labels = List.of();
        stage.labels().show(List.of());
        stage.host().subScene().setCamera(null);
        shapes.clear();
    }

    @Override
    public void listen(MapPointer listener) {
        pointer = listener;
    }

    @Override
    public void setPointerEnabled(boolean enabled) {
        stage.setMouseTransparent(!enabled);
    }

    @Override
    public void show(MapPicture picture) {
        shapes.show(picture);
    }

    @Override
    public void select(MapNode node) {
        shapes.select(node);
    }

    @Override
    public void hover(MapNode node) {
        shapes.hover(node);
    }

    @Override
    public void label(List<LabelRequest> requests) {
        labels = List.copyOf(requests);
        placeLabels();
    }

    @Override
    public void pulses(double[] positions, ProtocolFamily[] families, int count) {
        shapes.pulses(positions, families, count);
    }

    @Override
    public void beacon(double x, double z, double radius, double strength) {
        shapes.beacon(x, z, radius, strength);
    }

    @Override
    public void cameraMoved() {
        if (width() <= 0 || height() <= 0) {
            return;
        }
        projection.update(camera.camera(), width(), height());
        shapes.setDetail(camera.pixelsPerUnit(height()));
        placeLabels();
    }

    @Override
    public double width() {
        return stage.getWidth();
    }

    @Override
    public double height() {
        return stage.getHeight();
    }

    @Override
    public void rests(double x, double y, Node picked) {
        if (pointer != null) {
            pointer.hovered(MapWorld3D.nodeIdOf(picked));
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
            pointer.clicked(MapWorld3D.nodeIdOf(picked), clicks);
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

    private void resized() {
        if (pointer != null) {
            pointer.resized(width(), height());
        }
    }

    private void placeLabels() {
        if (width() <= 0 || height() <= 0) {
            return;
        }
        int budget = LabelPlanner.budgetFor(width(), height());
        stage.labels().show(planner.plan(labels, projection, width(), height(), budget));
    }
}
