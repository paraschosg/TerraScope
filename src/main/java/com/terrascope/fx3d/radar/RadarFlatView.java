package com.terrascope.fx3d.radar;

import com.terrascope.fx3d.kit.FlatProjection;
import com.terrascope.fx3d.kit.FlatSurface;
import com.terrascope.fx3d.kit.LabelFont;
import com.terrascope.fx3d.kit.LabelPlanner;
import com.terrascope.fx3d.kit.LabelRequest;
import com.terrascope.fx3d.kit.Motion;
import com.terrascope.fx3d.kit.Painter;
import com.terrascope.fx3d.kit.PlacedLabel;
import com.terrascope.fx3d.kit.PointerTracker;
import com.terrascope.fx3d.kit.ScenePalette;
import javafx.scene.Node;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;

import java.util.List;

/**
 * The radar seen from straight above on a canvas, for computers without 3D: the same disc, rings,
 * spokes, progress arc, sweep, blips, ripples, selection and labels as the 3D view.
 */
public final class RadarFlatView implements RadarView, PointerTracker.Listener {

    private static final double FILL = 0.92;
    private static final double SMALLEST_BLIP_PIXELS = 2.6;
    private static final double REACH_PIXELS = 4;
    private static final int SWEEP_STEPS = 10;
    private static final double HAIRLINE = 1;
    private static final double RIM = 2;
    private static final double MARK = 2;

    private final boolean highContrast;
    private final LabelFont font = new LabelFont();
    private final LabelPlanner planner = new LabelPlanner(font);
    private final FlatProjection projection = new FlatProjection();
    private final FlatSurface surface;
    private final PointerTracker tracker;
    private final RadarModel.Blip[] rippling = new RadarModel.Blip[RadarModel.RIPPLES];

    private Pointer pointer;
    private RadarModel model;
    private double time;
    private Motion motion = Motion.STILL;
    private String hoveredKey;
    private long drawnVersion = -1;
    private String drawnHover;
    private boolean movingShown;

    /** @param highContrast true = hairlines in the darkest grey, for a Windows contrast theme */
    public RadarFlatView(boolean highContrast) {
        this.highContrast = highContrast;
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
        model = null;
    }

    @Override
    public void listen(Pointer listener) {
        pointer = listener;
    }

    @Override
    public boolean animating(RadarModel radar, double now, Motion current) {
        return current == Motion.FULL && (radar.scanning() || radar.settling(now));
    }

    @Override
    public void draw(RadarModel radar, double now, Motion current, String hovered) {
        model = radar;
        time = now;
        motion = current;
        hoveredKey = hovered;
        boolean changed = radar.version() != drawnVersion || !java.util.Objects.equals(hovered, drawnHover);
        boolean settling = current == Motion.FULL && radar.settling(now);
        if (changed || settling) {
            drawnVersion = radar.version();
            drawnHover = hovered;
            paintStill();
        }
        boolean moving = current == Motion.FULL && (radar.scanning() || settling);
        if (moving || movingShown) {
            paintMoving();
            movingShown = moving;
        }
    }

    @Override
    public void rests(double x, double y, Node picked) {
        if (pointer != null) {
            pointer.hovered(blipAt(x, y));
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
        if (pointer != null && clicks == 1) {
            pointer.clicked(blipAt(x, y));
        }
    }

    @Override
    public void dragged(double right, double down) {
    }

    @Override
    public boolean scrolled(double notches) {
        return false;
    }

    String blipAt(double x, double y) {
        if (model == null) {
            return null;
        }
        String nearest = null;
        double nearestDistance = Double.MAX_VALUE;
        for (RadarModel.Blip blip : model.blips()) {
            projection.project(blip.x(), 0, blip.z());
            double distance = Math.hypot(projection.screenX() - x, projection.screenY() - y);
            if (distance <= blipPixels(blip, 1) + REACH_PIXELS && distance < nearestDistance) {
                nearest = blip.key();
                nearestDistance = distance;
            }
        }
        return nearest;
    }

    private void resized() {
        double width = surface.getWidth();
        double height = surface.getHeight();
        if (!(width > 0) || !(height > 0)) {
            return;
        }
        double pixelsPerUnit = Math.min(width, height) / 2 * FILL / RadarModel.DISC_RADIUS;
        projection.update(Radar3DView.YAW, 0, 0, pixelsPerUnit, width / 2, height / 2);
        if (model != null) {
            paintStill();
            paintMoving();
        }
    }

    private void paintStill() {
        double width = surface.getWidth();
        double height = surface.getHeight();
        if (model == null || !(width > 0) || !(height > 0)) {
            return;
        }
        List<LabelRequest> requests = Radar3DView.requests(model, hoveredKey);
        List<PlacedLabel> labels = planner.plan(requests, projection, width, height,
                LabelPlanner.budgetFor(width, height));
        surface.paintStill(painter -> still(painter, labels));
    }

    private void paintMoving() {
        if (model == null || !(surface.getWidth() > 0) || !(surface.getHeight() > 0)) {
            return;
        }
        surface.paintMoving(this::moving);
    }

    private void still(Painter painter, List<PlacedLabel> labels) {
        Color hairline = highContrast ? ScenePalette.CONTRAST_HAIRLINE : ScenePalette.RING;
        Color rim = highContrast ? ScenePalette.CONTRAST_HAIRLINE : ScenePalette.RADAR_RIM;
        projection.project(0, 0, 0);
        double cx = projection.screenX();
        double cy = projection.screenY();
        double scale = projection.pixelsPerUnit();
        double radius = RadarModel.DISC_RADIUS * scale;
        painter.disc(cx, cy, radius, ScenePalette.RADAR_DISC);
        for (int ring = 1; ring < RadarModel.RINGS; ring++) {
            painter.ring(cx, cy, radius * ring / RadarModel.RINGS, HAIRLINE, hairline);
        }
        for (int spoke = 0; spoke < 12; spoke++) {
            double angle = Math.toRadians(screenAngle(Math.toRadians(spoke * 30)));
            double from = radius * 0.06;
            painter.line(cx + from * Math.cos(angle), cy + from * Math.sin(angle),
                    cx + radius * Math.cos(angle), cy + radius * Math.sin(angle), HAIRLINE, hairline);
        }
        painter.ring(cx, cy, radius, RIM, rim);
        if (model.progress() > 0) {
            double arcWidth = Math.max(2, 6 * scale);
            painter.arc(cx, cy, radius - arcWidth / 2, screenAngle(0), model.progress() * 360, arcWidth,
                    ScenePalette.ACCENT_MARK);
        }
        painter.disc(cx, cy, Math.max(RadarModel.HUB_RADIUS * scale, 4), ScenePalette.GATEWAY);

        RadarModel.Blip selected = model.selected();
        boolean full = motion == Motion.FULL;
        for (RadarModel.Blip blip : model.blips()) {
            double grown = full ? blip.growth(time) : 1;
            if (grown <= 0.02) {
                continue;
            }
            projection.project(blip.x(), 0, blip.z());
            double x = projection.screenX();
            double y = projection.screenY();
            double pixels = blipPixels(blip, grown);
            if (blip == selected) {
                painter.disc(x, y, pixels * 2, ScenePalette.withAlpha(ScenePalette.ACCENT_MARK, ScenePalette.HALO_ALPHA));
                painter.ring(x, y, pixels * 3.2, MARK, ScenePalette.ACCENT_MARK);
            } else if (blip.fresh()) {
                painter.ring(x, y, pixels * 1.8, 1.5, ScenePalette.ACCENT_MARK);
            }
            painter.disc(x, y, pixels, blip.fresh() ? ScenePalette.HOST_NEW : ScenePalette.HOST_ONLINE);
        }
        RadarModel.Blip hovered = model.blipByKey(hoveredKey);
        if (hovered != null) {
            projection.project(hovered.x(), 0, hovered.z());
            painter.disc(projection.screenX(), projection.screenY(), blipPixels(hovered, 1) * 1.12,
                    ScenePalette.ACCENT_MARK);
        }
        for (int i = labels.size() - 1; i >= 0; i--) {
            painter.label(labels.get(i));
        }
    }

    private void moving(Painter painter) {
        if (motion != Motion.FULL) {
            return;
        }
        projection.project(0, 0, 0);
        double cx = projection.screenX();
        double cy = projection.screenY();
        double scale = projection.pixelsPerUnit();
        if (model.scanning()) {
            double lead = RadarModel.sweepBearing(time);
            double step = RadarModel.SWEEP_DEGREES / SWEEP_STEPS;
            for (int i = 0; i < SWEEP_STEPS; i++) {
                double share = (i + 1) / (double) SWEEP_STEPS;
                double from = lead - Math.toRadians(RadarModel.SWEEP_DEGREES - i * step);
                painter.wedge(cx, cy, RadarModel.DISC_RADIUS * scale, screenAngle(from), step,
                        ScenePalette.withAlpha(ScenePalette.SWEEP, ScenePalette.SWEEP_ALPHA * share * share));
            }
            double angle = Math.toRadians(screenAngle(lead));
            painter.line(cx, cy, cx + RadarModel.DISC_RADIUS * scale * Math.cos(angle),
                    cy + RadarModel.DISC_RADIUS * scale * Math.sin(angle), 1.5, ScenePalette.SWEEP);
        }
        int count = model.ripples(time, rippling);
        for (int i = 0; i < count; i++) {
            RadarModel.Blip blip = rippling[i];
            double run = Math.clamp((time - blip.foundAt()) / RadarModel.RIPPLE_SECONDS, 0.0, 1.0);
            double radius = RadarModel.RIPPLE_FROM + (RadarModel.RIPPLE_TO - RadarModel.RIPPLE_FROM) * run;
            projection.project(blip.x(), 0, blip.z());
            painter.ring(projection.screenX(), projection.screenY(), radius * scale, MARK,
                    ScenePalette.withAlpha(ScenePalette.ACCENT_MARK, ScenePalette.RIPPLE_ALPHA * (1 - run)));
        }
    }

    private double blipPixels(RadarModel.Blip blip, double grown) {
        return Math.max(blip.radius() * projection.pixelsPerUnit(), SMALLEST_BLIP_PIXELS) * grown;
    }

    /** The screen angle, degrees clockwise from the right, of a bearing on the disc. */
    private double screenAngle(double bearing) {
        projection.project(0, 0, 0);
        double cx = projection.screenX();
        double cy = projection.screenY();
        projection.project(Math.sin(bearing) * 100, 0, Math.cos(bearing) * 100);
        return Math.toDegrees(Math.atan2(projection.screenY() - cy, projection.screenX() - cx));
    }
}
