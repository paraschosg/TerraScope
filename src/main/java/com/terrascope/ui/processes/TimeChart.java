package com.terrascope.ui.processes;

import com.terrascope.model.system.SystemUnits;
import com.terrascope.ui.kit.Palette;
import com.terrascope.ui.kit.Theme;
import javafx.geometry.VPos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Label;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;
import javafx.scene.text.TextAlignment;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * A rolling line chart of the last {@code capacity} samples, newest on the right: 2 px lines, three
 * recessive grid lines, one y axis (a fraction 0-100 %, or bytes per second scaled to a round
 * maximum), and on hover a crosshair with a tooltip of every series' value at that moment. A
 * sparkline drops the axes and the hover. JavaFX thread only.
 */
final class TimeChart extends Region {

    enum Scale { FRACTION, BYTES_PER_SECOND }

    /** One line: what it is and its colour. */
    record Series(String label, Color color) {
        Series {
            Objects.requireNonNull(label);
            Objects.requireNonNull(color);
        }
    }

    private static final double AXIS_WIDTH = 64;
    private static final double BOTTOM = 18;
    private static final double TOP = 6;

    private final Scale scale;
    private final int capacity;
    private final boolean sparkline;
    private final Canvas canvas = new Canvas();
    private final Label tooltip = new Label();
    private List<Series> series = List.of();
    private List<double[]> values = List.of();
    private int count;
    private int head;
    private double hoverX = -1;

    TimeChart(Scale scale, int capacity, boolean sparkline) {
        this.scale = scale;
        this.capacity = capacity;
        this.sparkline = sparkline;
        getStyleClass().add(sparkline ? "ts-processes-sparkline" : "ts-processes-chart");
        tooltip.getStyleClass().add("ts-processes-chart-tip");
        tooltip.setVisible(false);
        tooltip.setManaged(false);
        tooltip.setMouseTransparent(true);
        getChildren().addAll(canvas, tooltip);
        if (!sparkline) {
            setOnMouseMoved(e -> {
                hoverX = e.getX();
                draw();
            });
            setOnMouseExited(e -> {
                hoverX = -1;
                draw();
            });
        }
        setMinSize(sparkline ? 40 : 120, sparkline ? 18 : 80);
    }

    void setSeries(List<Series> lines) {
        series = List.copyOf(lines);
        values = new ArrayList<>();
        for (int i = 0; i < series.size(); i++) {
            values.add(new double[capacity]);
        }
        count = 0;
        head = 0;
        draw();
    }

    /** Appends one sample per series (in series order); negative or NaN values are gaps. */
    void push(double... sample) {
        for (int i = 0; i < values.size(); i++) {
            values.get(i)[head] = i < sample.length ? sample[i] : Double.NaN;
        }
        head = (head + 1) % capacity;
        count = Math.min(capacity, count + 1);
        draw();
    }

    void clear() {
        count = 0;
        head = 0;
        draw();
    }

    int samples() {
        return count;
    }

    /** The newest value of a series, or NaN. */
    double latest(int seriesIndex) {
        return count == 0 ? Double.NaN : at(seriesIndex, count - 1);
    }

    /** The value {@code index} samples from the oldest kept one. */
    private double at(int seriesIndex, int index) {
        int start = (head - count + capacity) % capacity;
        return values.get(seriesIndex)[(start + index) % capacity];
    }

    @Override
    protected void layoutChildren() {
        double w = snapSizeX(getWidth());
        double h = snapSizeY(getHeight());
        if (canvas.getWidth() != w || canvas.getHeight() != h) {
            canvas.setWidth(w);
            canvas.setHeight(h);
            draw();
        }
        if (tooltip.isVisible()) {
            tooltip.autosize();
        }
    }

    @Override
    protected double computePrefWidth(double height) {
        return sparkline ? 96 : 480;
    }

    @Override
    protected double computePrefHeight(double width) {
        return sparkline ? 28 : 220;
    }

    private void draw() {
        double w = canvas.getWidth();
        double h = canvas.getHeight();
        GraphicsContext g = canvas.getGraphicsContext2D();
        g.clearRect(0, 0, w, h);
        if (w <= 0 || h <= 0) {
            return;
        }
        double left = sparkline ? 1 : 0;
        double right = sparkline ? w - 1 : w - AXIS_WIDTH;
        double top = sparkline ? 2 : TOP;
        double bottom = sparkline ? h - 2 : h - BOTTOM;
        double max = maximum();

        if (!sparkline) {
            g.setFont(Theme.mono(11));
            g.setTextBaseline(VPos.CENTER);
            g.setTextAlign(TextAlignment.LEFT);
            g.setLineWidth(1);
            for (int i = 0; i <= 2; i++) {
                double y = Math.round(top + (bottom - top) * i / 2.0) + 0.5;
                g.setStroke(i == 2 ? Palette.BORDER.darker() : Palette.BORDER);
                g.strokeLine(left, y, right, y);
                g.setFill(Palette.TEXT_SECONDARY);
                g.fillText(axisLabel(max * (2 - i) / 2.0), right + 8, y);
            }
            g.setTextBaseline(VPos.BOTTOM);
            g.fillText((capacity) + " seconds ago", left, h - 1);
            g.setTextAlign(TextAlignment.RIGHT);
            g.fillText("now", right, h - 1);
        }

        double step = (right - left) / Math.max(1, capacity - 1);
        g.setLineCap(StrokeLineCap.ROUND);
        g.setLineJoin(StrokeLineJoin.ROUND);
        g.setLineWidth(sparkline ? 1.5 : 2);
        for (int s = 0; s < series.size(); s++) {
            g.setStroke(series.get(s).color());
            g.beginPath();
            boolean drawing = false;
            for (int i = 0; i < count; i++) {
                double v = at(s, i);
                double x = right - (count - 1 - i) * step;
                if (Double.isNaN(v) || v < 0) {
                    drawing = false;
                    continue;
                }
                double y = bottom - (bottom - top) * Math.min(1, v / max);
                if (drawing) {
                    g.lineTo(x, y);
                } else {
                    g.moveTo(x, y);
                    drawing = true;
                }
            }
            g.stroke();
        }

        if (!sparkline && hoverX >= left && hoverX <= right && count > 0) {
            int index = (int) Math.round(count - 1 - (right - hoverX) / step);
            if (index >= 0 && index < count) {
                double x = Math.round(right - (count - 1 - index) * step) + 0.5;
                g.setStroke(Palette.TEXT_SECONDARY);
                g.setLineWidth(1);
                g.strokeLine(x, top, x, bottom);
                StringBuilder text = new StringBuilder();
                int ago = count - 1 - index;
                text.append(ago == 0 ? "Now" : ago + (ago == 1 ? " second ago" : " seconds ago"));
                for (int s = 0; s < series.size(); s++) {
                    double v = at(s, index);
                    text.append('\n').append(series.size() > 1 ? series.get(s).label() + ": " : "")
                            .append(Double.isNaN(v) || v < 0 ? "—" : valueLabel(v));
                    // A ≥ 8 px marker with a surface ring on the hovered point.
                    if (!Double.isNaN(v) && v >= 0) {
                        double y = bottom - (bottom - top) * Math.min(1, v / max);
                        g.setFill(Palette.SURFACE);
                        g.fillOval(x - 5, y - 5, 10, 10);
                        g.setFill(series.get(s).color());
                        g.fillOval(x - 4, y - 4, 8, 8);
                    }
                }
                tooltip.setText(text.toString());
                tooltip.setVisible(true);
                tooltip.autosize();
                double tipX = x + 12 + tooltip.getWidth() > right ? x - 12 - tooltip.getWidth() : x + 12;
                tooltip.relocate(Math.max(0, tipX), top + 4);
                return;
            }
        }
        tooltip.setVisible(false);
    }

    private double maximum() {
        if (scale == Scale.FRACTION) {
            return 1;
        }
        double max = 0;
        for (int s = 0; s < series.size(); s++) {
            for (int i = 0; i < count; i++) {
                double v = at(s, i);
                if (!Double.isNaN(v)) {
                    max = Math.max(max, v);
                }
            }
        }
        return niceMaximum(max);
    }

    /** The next round value at or above {@code value}: 1, 2 or 5 times a power of 1024-based units. */
    static double niceMaximum(double value) {
        if (value <= 1024) {
            return 1024;
        }
        double unit = Math.pow(1024, Math.floor(Math.log(value) / Math.log(1024)));
        double scaled = value / unit;
        double nice = scaled <= 1 ? 1 : scaled <= 2 ? 2 : scaled <= 5 ? 5 : scaled <= 10 ? 10 : scaled <= 20 ? 20
                : scaled <= 50 ? 50 : scaled <= 100 ? 100 : scaled <= 200 ? 200 : scaled <= 500 ? 500 : 1024;
        return nice * unit;
    }

    private String axisLabel(double value) {
        return scale == Scale.FRACTION ? Math.round(value * 100) + " %" : SystemUnits.bytes(Math.round(value)) + "/s";
    }

    private String valueLabel(double value) {
        return scale == Scale.FRACTION ? String.format(Locale.ROOT, "%.0f %%", value * 100)
                : SystemUnits.bytes(Math.round(value)) + "/s";
    }

}
