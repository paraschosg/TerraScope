package com.terrascope.ui.dashboard;

import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.ui.kit.Palette;
import com.terrascope.ui.kit.Theme;
import javafx.geometry.VPos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Label;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.text.TextAlignment;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * A calendar heatmap of activity: one column per day for the last {@link #DAYS} days (oldest left),
 * one row per hour, each cell shaded by how much happened in that hour. Sequential single-hue ramp
 * (warm, light to dark; empty cells neutral) with a legend; hovering a cell tells what happened in
 * it. JavaFX thread only.
 */
final class ActivityHeatmap extends Region {

    static final int DAYS = 84;
    static final int HOURS = 24;
    private static final double LEFT = 40;
    private static final double BOTTOM = 20;
    private static final double GAP = 1;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    /** Five steps from the warm ramp, light to dark; index 0 is "nothing". */
    static final List<Color> RAMP = List.of(Palette.N100, Palette.ACCENT_BORDER,
            Palette.ACCENT_BORDER.interpolate(Palette.ACCENT_MARK, 0.5), Palette.ACCENT_MARK, Palette.ACCENT_HOVER,
            Palette.ACCENT_PRESSED);

    private final Canvas canvas = new Canvas();
    private final Label tooltip = new Label();
    private final ZoneId zone;
    /** Counts per cell, and per kind for the tooltip. */
    private int[][] counts = new int[DAYS][HOURS];
    private final Map<ActivityKind, int[][]> byKind = new EnumMap<>(ActivityKind.class);
    private LocalDate lastDay = LocalDate.now();
    private int max;
    private int hoverDay = -1;
    private int hoverHour = -1;

    ActivityHeatmap(ZoneId zone) {
        this.zone = zone;
        getStyleClass().add("ts-dash-heatmap");
        tooltip.getStyleClass().add("ts-dash-heatmap-tip");
        tooltip.setVisible(false);
        tooltip.setManaged(false);
        tooltip.setMouseTransparent(true);
        getChildren().addAll(canvas, tooltip);
        setOnMouseMoved(e -> hover(e.getX(), e.getY()));
        setOnMouseExited(e -> {
            hoverDay = -1;
            draw();
        });
        setMinHeight(150);
        // The squares follow the width; the height follows the squares.
        widthProperty().addListener((o, was, now) -> {
            double height = HOURS * cellFor(now.doubleValue()) + BOTTOM;
            setMinHeight(height);
            setPrefHeight(height);
        });
    }

    private static double cellFor(double width) {
        return width > 0 ? Math.max(3, Math.min(14, (width - LEFT) / DAYS)) : 9;
    }

    /** Fills the grid from the entries that pass {@code filter}, ending on {@code today}. */
    void show(List<ActivityEntry> entries, Predicate<ActivityEntry> filter, Instant now) {
        counts = new int[DAYS][HOURS];
        byKind.clear();
        lastDay = now.atZone(zone).toLocalDate();
        LocalDate firstDay = lastDay.minusDays(DAYS - 1);
        max = 0;
        int total = 0;
        int[] perHour = new int[HOURS];
        for (ActivityEntry e : entries) {
            if (!filter.test(e)) {
                continue;
            }
            ZonedDateTime at = e.at().atZone(zone);
            LocalDate day = at.toLocalDate();
            if (day.isBefore(firstDay) || day.isAfter(lastDay)) {
                continue;
            }
            int column = (int) (day.toEpochDay() - firstDay.toEpochDay());
            int hour = at.getHour();
            counts[column][hour]++;
            byKind.computeIfAbsent(e.kind(), k -> new int[DAYS][HOURS])[column][hour]++;
            max = Math.max(max, counts[column][hour]);
            perHour[hour]++;
            total++;
        }
        int busiest = 0;
        for (int h = 1; h < HOURS; h++) {
            if (perHour[h] > perHour[busiest]) {
                busiest = h;
            }
        }
        setAccessibleText(total == 0 ? "No activity in the last 12 weeks"
                : total + " events in the last 12 weeks; busiest hour " + String.format(Locale.ROOT, "%02d:00", busiest));
        draw();
    }

    int total() {
        int sum = 0;
        for (int[] day : counts) {
            for (int c : day) {
                sum += c;
            }
        }
        return sum;
    }

    int count(int dayIndex, int hour) {
        return counts[dayIndex][hour];
    }

    /**
     * The ramp step for a count: 0 for none, then five steps relative to the busiest cell on a
     * square-root scale, so one very busy hour does not wash out every other.
     */
    static int step(int count, int max) {
        if (count <= 0 || max <= 0) {
            return 0;
        }
        double share = Math.sqrt((double) count / max);
        return Math.clamp(1 + (int) Math.floor(share * (RAMP.size() - 1) - 1e-9), 1, RAMP.size() - 1);
    }

    private double cell() {
        double byHeight = (getHeight() - BOTTOM) / HOURS;
        return Math.max(3, Math.min(cellFor(getWidth()), byHeight));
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
    public javafx.geometry.Orientation getContentBias() {
        return javafx.geometry.Orientation.HORIZONTAL;
    }

    @Override
    protected double computePrefHeight(double width) {
        double c = width > 0 ? Math.max(3, Math.min(14, (width - LEFT) / DAYS)) : 9;
        return HOURS * c + BOTTOM;
    }

    @Override
    protected double computePrefWidth(double height) {
        return LEFT + DAYS * 9;
    }

    private void draw() {
        double w = canvas.getWidth();
        double h = canvas.getHeight();
        GraphicsContext g = canvas.getGraphicsContext2D();
        g.clearRect(0, 0, w, h);
        if (w <= 0 || h <= 0) {
            return;
        }
        double c = cell();
        g.setFont(Theme.mono(10));
        g.setFill(Palette.TEXT_SECONDARY);
        g.setTextAlign(TextAlignment.RIGHT);
        g.setTextBaseline(VPos.CENTER);
        for (int hour = 0; hour < HOURS; hour += 6) {
            g.fillText(String.format(Locale.ROOT, "%02d:00", hour), LEFT - 6, hour * c + c / 2);
        }
        LocalDate first = lastDay.minusDays(DAYS - 1);
        g.setTextAlign(TextAlignment.LEFT);
        g.setTextBaseline(VPos.TOP);
        for (int d = 0; d < DAYS; d++) {
            LocalDate day = first.plusDays(d);
            if (day.getDayOfWeek() == DayOfWeek.MONDAY && LEFT + d * c + 40 < w) {
                g.fillText(DAY.format(day), LEFT + d * c, HOURS * c + 4);
            }
            for (int hour = 0; hour < HOURS; hour++) {
                g.setFill(RAMP.get(step(counts[d][hour], max)));
                g.fillRect(LEFT + d * c, hour * c, c - GAP, c - GAP);
            }
        }
        if (hoverDay >= 0) {
            g.setStroke(Palette.TEXT);
            g.setLineWidth(1.5);
            g.strokeRect(LEFT + hoverDay * c - 0.5, hoverHour * c - 0.5, c, c);
        }
    }

    private void hover(double x, double y) {
        double c = cell();
        int d = (int) Math.floor((x - LEFT) / c);
        int hour = (int) Math.floor(y / c);
        if (d < 0 || d >= DAYS || hour < 0 || hour >= HOURS) {
            hoverDay = -1;
            tooltip.setVisible(false);
            draw();
            return;
        }
        hoverDay = d;
        hoverHour = hour;
        LocalDate day = lastDay.minusDays(DAYS - 1).plusDays(d);
        StringBuilder text = new StringBuilder(day.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH))
                .append(' ').append(DAY.format(day))
                .append(String.format(Locale.ROOT, ", %02d:00–%02d:00", hour, (hour + 1) % 24));
        if (counts[d][hour] == 0) {
            text.append("\nNothing recorded");
        }
        for (Map.Entry<ActivityKind, int[][]> entry : byKind.entrySet()) {
            int n = entry.getValue()[d][hour];
            if (n > 0) {
                text.append('\n').append(n).append(' ').append(entry.getKey().label().toLowerCase(Locale.ROOT));
            }
        }
        tooltip.setText(text.toString());
        tooltip.setVisible(true);
        tooltip.autosize();
        double tx = LEFT + d * c + c + 8;
        if (tx + tooltip.getWidth() > getWidth()) {
            tx = LEFT + d * c - tooltip.getWidth() - 8;
        }
        tooltip.relocate(Math.max(0, tx), Math.max(0, hour * c - tooltip.getHeight() / 2));
        draw();
    }
}
