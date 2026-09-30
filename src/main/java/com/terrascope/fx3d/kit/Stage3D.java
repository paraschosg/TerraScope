package com.terrascope.fx3d.kit;

import javafx.scene.layout.Region;

/**
 * What a 3D view puts on screen: the sub scene with the world, and the label overlay on top of
 * it. Both always have the size of this region.
 */
public final class Stage3D extends Region {

    private final SubScenePane host;
    private final LabelOverlay labels;
    private final Runnable onResize;
    private double laidOutWidth = -1;
    private double laidOutHeight = -1;

    /** @param onResize called after the stage got a new size; the view then fits its camera and labels */
    public Stage3D(World3D world, OrbitCamera camera, LabelFont font, Runnable onResize) {
        this.host = new SubScenePane(world.root(), camera.camera(), ScenePalette.BACKDROP);
        this.labels = new LabelOverlay(font);
        this.onResize = onResize;
        host.setManaged(false);
        labels.setManaged(false);
        getChildren().addAll(host, labels);
        setMinSize(0, 0);
    }

    public SubScenePane host() {
        return host;
    }

    public LabelOverlay labels() {
        return labels;
    }

    @Override
    protected void layoutChildren() {
        double width = getWidth();
        double height = getHeight();
        host.resizeRelocate(0, 0, width, height);
        labels.resizeRelocate(0, 0, width, height);
        if (width != laidOutWidth || height != laidOutHeight) {
            laidOutWidth = width;
            laidOutHeight = height;
            onResize.run();
        }
    }

    @Override
    protected double computeMinWidth(double height) {
        return 0;
    }

    @Override
    protected double computeMinHeight(double width) {
        return 0;
    }

    @Override
    protected double computePrefWidth(double height) {
        return 0;
    }

    @Override
    protected double computePrefHeight(double width) {
        return 0;
    }
}
