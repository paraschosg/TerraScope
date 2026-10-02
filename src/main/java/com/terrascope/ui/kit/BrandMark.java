package com.terrascope.ui.kit;

import javafx.scene.AccessibleRole;
import javafx.scene.Group;
import javafx.scene.SnapshotParameters;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.Image;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Line;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.transform.Scale;

import java.util.ArrayList;
import java.util.List;

/**
 * The brand mark of DESIGN §I, drawn from paths: a 1.5 px n900 circle, four 3 px ticks and a 4 px
 * accent-mark centre dot on a 24 px grid. {@link #node} for the UI, {@link #windowIcons} for the
 * stage. Use on the JavaFX thread.
 */
public final class BrandMark {

    private BrandMark() {
    }

    /** The mark at {@code size} px (24 is the design size), coloured by the theme. */
    public static StackPane node(double size) {
        double s = size / 24.0;
        Circle ring = new Circle(12, 12, 7.25);
        ring.getStyleClass().add("ts-brand-ring");
        ring.setStrokeWidth(1.5);
        Group group = new Group(ring);
        for (Line tick : ticks()) {
            tick.getStyleClass().add("ts-brand-tick");
            tick.setStrokeWidth(1.5);
            tick.setStrokeLineCap(StrokeLineCap.BUTT);
            group.getChildren().add(tick);
        }
        Circle dot = new Circle(12, 12, 2);
        dot.getStyleClass().add("ts-brand-dot");
        group.getChildren().add(dot);
        group.getTransforms().add(new Scale(s, s, 0, 0));
        StackPane pane = new StackPane(group);
        pane.getStyleClass().add("ts-brand-mark");
        pane.setMinSize(size, size);
        pane.setPrefSize(size, size);
        pane.setMaxSize(size, size);
        pane.setAccessibleRole(AccessibleRole.IMAGE_VIEW);
        pane.setAccessibleText("TerraScope");
        pane.setMouseTransparent(true);
        return pane;
    }

    /** Window icons at 16, 20, 24, 32, 40, 48, 64, 128 and 256 px, drawn with {@link Palette} on a transparent ground. */
    public static List<Image> windowIcons() {
        List<Image> images = new ArrayList<>();
        for (int size : new int[] {16, 20, 24, 32, 40, 48, 64, 128, 256}) {
            images.add(image(size));
        }
        return List.copyOf(images);
    }

    /** One rendering of the mark, transparent around it. */
    public static Image image(int size) {
        Canvas canvas = new Canvas(size, size);
        GraphicsContext g = canvas.getGraphicsContext2D();
        double s = size / 24.0;
        g.scale(s, s);
        double stroke = Math.max(1.5, 1.2 / s);
        g.setStroke(Palette.N900);
        g.setLineWidth(stroke);
        g.strokeOval(12 - 7.25, 12 - 7.25, 14.5, 14.5);
        g.setLineCap(StrokeLineCap.BUTT);
        for (Line tick : ticks()) {
            g.strokeLine(tick.getStartX(), tick.getStartY(), tick.getEndX(), tick.getEndY());
        }
        g.setFill(Palette.ACCENT_MARK);
        g.fillOval(10, 10, 4, 4);
        SnapshotParameters parameters = new SnapshotParameters();
        parameters.setFill(Color.TRANSPARENT);
        return canvas.snapshot(parameters, null);
    }

    private static List<Line> ticks() {
        return List.of(
                new Line(12, 1.5, 12, 4.5),
                new Line(12, 19.5, 12, 22.5),
                new Line(1.5, 12, 4.5, 12),
                new Line(19.5, 12, 22.5, 12));
    }
}
