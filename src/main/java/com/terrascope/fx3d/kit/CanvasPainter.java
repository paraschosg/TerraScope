package com.terrascope.fx3d.kit;

import javafx.geometry.VPos;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;
import javafx.scene.shape.ArcType;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.text.TextAlignment;

/** Paints on a JavaFX canvas. */
public final class CanvasPainter implements Painter {

    private final GraphicsContext graphics;
    private final LabelFont font;

    public CanvasPainter(GraphicsContext graphics, LabelFont font) {
        this.graphics = graphics;
        this.font = font;
        graphics.setLineCap(StrokeLineCap.BUTT);
    }

    @Override
    public void disc(double x, double y, double radius, Color fill) {
        graphics.setFill(fill);
        graphics.fillOval(x - radius, y - radius, 2 * radius, 2 * radius);
    }

    @Override
    public void ring(double x, double y, double radius, double width, Color stroke) {
        graphics.setStroke(stroke);
        graphics.setLineWidth(width);
        graphics.strokeOval(x - radius, y - radius, 2 * radius, 2 * radius);
    }

    @Override
    public void arc(double x, double y, double radius, double fromDegrees, double sweepDegrees,
                    double width, Color stroke) {
        graphics.setStroke(stroke);
        graphics.setLineWidth(width);
        graphics.strokeArc(x - radius, y - radius, 2 * radius, 2 * radius,
                -fromDegrees, -sweepDegrees, ArcType.OPEN);
    }

    @Override
    public void wedge(double x, double y, double radius, double fromDegrees, double sweepDegrees, Color fill) {
        graphics.setFill(fill);
        graphics.fillArc(x - radius, y - radius, 2 * radius, 2 * radius,
                -fromDegrees, -sweepDegrees, ArcType.ROUND);
    }

    @Override
    public void square(double x, double y, double half, Color fill) {
        graphics.setFill(fill);
        graphics.fillRect(x - half, y - half, 2 * half, 2 * half);
    }

    @Override
    public void triangle(double x, double y, double half, Color fill) {
        graphics.setFill(fill);
        graphics.fillPolygon(new double[] {x, x + half * 1.15, x - half * 1.15},
                new double[] {y - half * 1.1, y + half * 0.9, y + half * 0.9}, 3);
    }

    @Override
    public void line(double x0, double y0, double x1, double y1, double width, Color stroke) {
        graphics.setStroke(stroke);
        graphics.setLineWidth(width);
        graphics.strokeLine(x0, y0, x1, y1);
    }

    @Override
    public void label(PlacedLabel label) {
        graphics.setFill(label.style().fill());
        graphics.fillRoundRect(label.x(), label.y(), label.width(), label.height(),
                2 * PlacedLabel.CORNER, 2 * PlacedLabel.CORNER);
        graphics.setFill(label.style().text());
        graphics.setFont(font.font());
        graphics.setTextAlign(TextAlignment.LEFT);
        graphics.setTextBaseline(VPos.TOP);
        graphics.fillText(label.text(), label.x() + PlacedLabel.PADDING_X, label.y() + PlacedLabel.PADDING_Y);
    }
}
