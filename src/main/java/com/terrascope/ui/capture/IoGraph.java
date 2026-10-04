package com.terrascope.ui.capture;

import com.terrascope.model.capture.IoBucket;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Palette;
import com.terrascope.ui.kit.Theme;
import javafx.geometry.VPos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Pane;
import javafx.scene.text.Font;
import javafx.scene.text.TextAlignment;

import java.time.Duration;
import java.util.List;

/**
 * The I/O graph: packets per interval as a simple bar chart on a {@link Canvas}, in
 * {@link Palette} colours (accent-mark bars, n300 baseline, secondary text). When there are more
 * intervals than room, neighbouring ones are added together. The busiest interval and the time
 * span are written out, so the chart is never colour or shape alone. Use on the JavaFX thread.
 */
final class IoGraph extends Pane {

    private static final double LABEL_HEIGHT = 16;
    private final Canvas canvas = new Canvas();
    private List<IoBucket> buckets = List.of();

    IoGraph() {
        getChildren().add(canvas);
        getStyleClass().add("ts-io-graph");
        setMinHeight(96);
        setPrefHeight(120);
        setMinWidth(0);
        setPrefWidth(300);
        widthProperty().addListener((obs, was, now) -> draw());
        heightProperty().addListener((obs, was, now) -> draw());
        setAccessibleText("Packets over time: no data");
    }

    void show(List<IoBucket> data) {
        buckets = List.copyOf(data);
        draw();
    }

    @Override
    protected double computePrefWidth(double height) {
        return 300;
    }

    @Override
    protected void layoutChildren() {
        canvas.setWidth(Math.max(0, getWidth()));
        canvas.setHeight(Math.max(0, getHeight()));
        draw();
    }

    /** Packets per bar when {@code count} intervals share {@code bars} bars. */
    static long[] fold(List<IoBucket> buckets, int bars) {
        int n = buckets.size();
        if (n == 0 || bars <= 0) {
            return new long[0];
        }
        int per = (n + bars - 1) / bars;
        long[] out = new long[(n + per - 1) / per];
        for (int i = 0; i < n; i++) {
            out[i / per] += buckets.get(i).packets();
        }
        return out;
    }

    private void draw() {
        double w = canvas.getWidth();
        double h = canvas.getHeight();
        GraphicsContext g = canvas.getGraphicsContext2D();
        g.clearRect(0, 0, w, h);
        if (w < 20 || h < 40) {
            return;
        }
        g.setFill(Palette.SURFACE);
        g.fillRect(0, 0, w, h);
        double top = LABEL_HEIGHT + 4;
        double bottom = h - LABEL_HEIGHT - 2;
        Font font = Font.font(Theme.REGULAR, 11);
        g.setFont(font);
        g.setTextBaseline(VPos.TOP);
        g.setFill(Palette.TEXT_SECONDARY);
        if (buckets.isEmpty()) {
            g.setTextAlign(TextAlignment.LEFT);
            g.fillText("No packets yet", 0, 0);
            g.setStroke(Palette.N300);
            g.strokeLine(0, bottom + 0.5, w, bottom + 0.5);
            setAccessibleText("Packets over time: no packets yet");
            return;
        }
        int maxBars = (int) Math.max(1, Math.floor(w / 4));
        long[] bars = fold(buckets, maxBars);
        int per = (buckets.size() + bars.length - 1) / bars.length;
        long peak = 1;
        for (long v : bars) {
            peak = Math.max(peak, v);
        }
        long width = buckets.getFirst().widthNanos() * per;
        double perSecond = peak / (width / 1e9);
        String peakText = "Peak " + Formats.packetRate(perSecond);
        g.setTextAlign(TextAlignment.LEFT);
        g.fillText(peakText, 0, 0);
        double slot = w / bars.length;
        double barWidth = Math.max(1, slot - (slot >= 4 ? 1 : 0));
        g.setFill(Palette.ACCENT_MARK);
        for (int i = 0; i < bars.length; i++) {
            if (bars[i] == 0) {
                continue;
            }
            double barHeight = Math.max(1, (bottom - top) * bars[i] / peak);
            double x = i * slot;
            if (barWidth >= 4) {
                g.fillRoundRect(x, bottom - barHeight, barWidth, barHeight + 2, 2, 2);
            } else {
                g.fillRect(x, bottom - barHeight, barWidth, barHeight);
            }
        }
        g.setFill(Palette.SURFACE);
        g.fillRect(0, bottom, w, h - bottom);
        g.setStroke(Palette.N300);
        g.setLineWidth(1);
        g.strokeLine(0, bottom + 0.5, w, bottom + 0.5);
        g.setFill(Palette.TEXT_SECONDARY);
        g.setTextBaseline(VPos.BOTTOM);
        g.setTextAlign(TextAlignment.LEFT);
        g.fillText("0 s", 0, h);
        long spanNanos = buckets.getFirst().widthNanos() * buckets.size();
        String span = Formats.duration(Duration.ofNanos(spanNanos));
        g.setTextAlign(TextAlignment.RIGHT);
        g.fillText(span, w, h);
        setAccessibleText("Packets over " + span + ", peak " + Formats.packetRate(perSecond));
    }
}
