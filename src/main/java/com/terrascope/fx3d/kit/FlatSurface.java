package com.terrascope.fx3d.kit;

import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.transform.Scale;

import java.util.function.Consumer;

/**
 * The drawing surface of a 2D view: two canvases that follow the size of this region. What holds
 * still is drawn on the lower one and only redrawn when data, selection or size change; what
 * moves is drawn on the upper one, so a frame of animation repaints a handful of marks and not
 * the whole map.
 */
public final class FlatSurface extends Region {

    /** A canvas is a texture; this keeps it within what every graphics card accepts. */
    private static final double LONGEST_SIDE = 4096;

    private final Canvas still = new Canvas();
    private final Canvas moving = new Canvas();
    private final Scale back = new Scale(1, 1, 0, 0);
    private final LabelFont font;
    private final Runnable onResize;
    private double renderScale = 1;
    private double drawnWidth = -1;
    private double drawnHeight = -1;

    /** @param onResize called after the surface got a new size; the view then repaints both layers */
    public FlatSurface(LabelFont font, Runnable onResize) {
        this.font = font;
        this.onResize = onResize;
        for (Canvas canvas : new Canvas[] {still, moving}) {
            canvas.setManaged(false);
            canvas.setMouseTransparent(true);
            canvas.getTransforms().add(back);
        }
        getChildren().addAll(still, moving);
        setMinSize(0, 0);
    }

    /** Clears the lower layer to the backdrop and hands out its painter. */
    public void paintStill(Consumer<Painter> drawing) {
        paint(still, ScenePalette.BACKDROP, drawing);
    }

    /** Clears the upper layer to transparent and hands out its painter. */
    public void paintMoving(Consumer<Painter> drawing) {
        paint(moving, null, drawing);
    }

    /** See {@link SubScenePane#setRenderScale}. */
    public void setRenderScale(double scale) {
        renderScale = scale >= 0.25 && scale <= 8 ? scale : 1.0;
        drawnWidth = -1;
        requestLayout();
    }

    @Override
    protected void layoutChildren() {
        double width = Math.min(getWidth(), LONGEST_SIDE / renderScale);
        double height = Math.min(getHeight(), LONGEST_SIDE / renderScale);
        if (width == drawnWidth && height == drawnHeight) {
            return;
        }
        drawnWidth = width;
        drawnHeight = height;
        back.setX(1 / renderScale);
        back.setY(1 / renderScale);
        for (Canvas canvas : new Canvas[] {still, moving}) {
            canvas.setWidth(Math.ceil(width * renderScale));
            canvas.setHeight(Math.ceil(height * renderScale));
        }
        onResize.run();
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

    private void paint(Canvas canvas, Color backdrop, Consumer<Painter> drawing) {
        GraphicsContext graphics = canvas.getGraphicsContext2D();
        // Clearing the whole canvas under the identity transform also empties its command
        // buffer, which would otherwise grow while the canvas is not on screen.
        graphics.setTransform(1, 0, 0, 1, 0, 0);
        graphics.clearRect(0, 0, canvas.getWidth(), canvas.getHeight());
        if (backdrop != null) {
            graphics.setFill(backdrop);
            graphics.fillRect(0, 0, canvas.getWidth(), canvas.getHeight());
        }
        graphics.setTransform(renderScale, 0, 0, renderScale, 0, 0);
        drawing.accept(new CanvasPainter(graphics, font));
    }
}
