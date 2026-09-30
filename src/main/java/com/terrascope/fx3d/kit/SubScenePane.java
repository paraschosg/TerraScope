package com.terrascope.fx3d.kit;

import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.scene.Camera;
import javafx.scene.Parent;
import javafx.scene.SceneAntialiasing;
import javafx.scene.SubScene;
import javafx.scene.layout.Region;
import javafx.scene.paint.Paint;
import javafx.scene.transform.Scale;

/**
 * A host that makes a {@link SubScene} resizable. A sub scene reports its current size as its
 * minimum, so a parent that manages one can grow but never shrink. Here the sub scene is an
 * unmanaged child that follows the size of this region, and this region asks for nothing.
 *
 * <p>With a render scale of s the sub scene is rendered with s times the pixels in each
 * direction and scaled back. A snapshot at scale s sets it, because scaling a finished 3D
 * picture changes its lighting and blurs it.
 */
public final class SubScenePane extends Region {

    private final SubScene subScene;
    private final DoubleProperty renderScale = new SimpleDoubleProperty(this, "renderScale", 1.0);

    public SubScenePane(Parent world, Camera camera, Paint fill) {
        subScene = new SubScene(world, 16, 16, true, SceneAntialiasing.BALANCED);
        subScene.setManaged(false);
        subScene.setCamera(camera);
        subScene.setFill(fill);
        Scale back = new Scale(1, 1, 0, 0);
        back.xProperty().bind(renderScale.map(scale -> 1.0 / scale.doubleValue()));
        back.yProperty().bind(renderScale.map(scale -> 1.0 / scale.doubleValue()));
        subScene.getTransforms().add(back);
        subScene.widthProperty().bind(widthProperty().multiply(renderScale));
        subScene.heightProperty().bind(heightProperty().multiply(renderScale));
        getChildren().add(subScene);
        setMinSize(0, 0);
    }

    public SubScene subScene() {
        return subScene;
    }

    /** @param scale 1 = one rendered pixel per logical pixel; values below 0.25 or not a number count as 1 */
    public void setRenderScale(double scale) {
        renderScale.set(scale >= 0.25 && scale <= 8 ? scale : 1.0);
    }

    public double renderScale() {
        return renderScale.get();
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
