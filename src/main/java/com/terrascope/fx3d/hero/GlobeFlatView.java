package com.terrascope.fx3d.hero;

import com.terrascope.fx3d.kit.FlatSurface;
import com.terrascope.fx3d.kit.LabelFont;
import com.terrascope.fx3d.kit.Painter;
import com.terrascope.fx3d.kit.ScenePalette;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;

import java.util.List;

/**
 * The globe drawn flat, for computers without 3D: the same globe, graticule, hosts, arcs, orbits
 * and satellites seen along the same line of sight, without light. What lies behind the globe is
 * drawn before it, what lies in front after it. Mouse-transparent.
 */
public final class GlobeFlatView implements GlobeView {

    private static final double LINE = 1;
    private static final double ARC_LINE = 1.4;

    private final GlobeModel model;
    private final Color wireMajor;
    private final Color wire;
    private final FlatSurface surface;
    private final double[] point = new double[3];
    private final double[] other = new double[3];
    private final double downY = Math.cos(Math.toRadians(PITCH));
    private final double downZ = Math.sin(Math.toRadians(PITCH));
    private final double forwardY = -Math.sin(Math.toRadians(PITCH));
    private final double forwardZ = Math.cos(Math.toRadians(PITCH));
    private double time;
    private double centreX;
    private double centreY;
    private double scale = 1;

    /** @param highContrast true = graticule in the darkest grey, for a Windows contrast theme */
    public GlobeFlatView(GlobeModel model, boolean highContrast) {
        this.model = model;
        this.wireMajor = highContrast ? ScenePalette.CONTRAST_HAIRLINE : ScenePalette.GLOBE_WIRE_MAJOR;
        this.wire = highContrast ? ScenePalette.CONTRAST_HAIRLINE : ScenePalette.GLOBE_WIRE;
        this.surface = new FlatSurface(new LabelFont(), this::resized);
        surface.setMouseTransparent(true);
    }

    @Override
    public Region content() {
        return surface;
    }

    @Override
    public void setRenderScale(double renderScale) {
        surface.setRenderScale(renderScale);
    }

    @Override
    public void dispose() {
    }

    @Override
    public void draw(double at) {
        time = at;
        repaint();
    }

    private void resized() {
        double width = surface.getWidth();
        double height = surface.getHeight();
        if (!(width > 0) || !(height > 0)) {
            return;
        }
        scale = GlobeView.pixelsPerUnit(width, height);
        centreX = GlobeView.centreX(width);
        centreY = height / 2;
        repaint();
    }

    private void repaint() {
        if (!(surface.getWidth() > 0) || !(surface.getHeight() > 0)) {
            return;
        }
        surface.paintStill(this::paint);
    }

    private void paint(Painter painter) {
        double spin = GlobeModel.spin(time);
        orbits(painter, false);
        satellites(painter, false);
        painter.disc(centreX, centreY, GlobeModel.RADIUS * scale, ScenePalette.GLOBE_CORE);
        graticule(painter, spin);
        for (GlobeModel.Arc arc : model.arcs()) {
            double[] p = arc.points();
            for (int s = 0; s + 5 < p.length; s += 3) {
                segment(painter, p[s], p[s + 1], p[s + 2], p[s + 3], p[s + 4], p[s + 5], spin, ARC_LINE, arc.colour());
            }
        }
        for (GlobeModel.Host host : model.hosts()) {
            GlobeModel.globeToWorld(host.x(), host.y(), host.z(), spin, point);
            if (depth(point) < 0) {
                painter.disc(screenX(point), screenY(point), Math.max(1.5, host.radius() * scale), host.colour());
            }
        }
        orbits(painter, true);
        satellites(painter, true);
    }

    private void graticule(Painter painter, double spin) {
        double r = GlobeModel.RADIUS;
        int step = (int) GlobeModel.GRATICULE_DEGREES;
        for (int longitude = 0; longitude < 360; longitude += step) {
            Color colour = longitude % 90 == 0 ? wireMajor : wire;
            double lon = Math.toRadians(longitude);
            for (int s = 0; s < GlobeModel.MERIDIAN_PIECES; s++) {
                double[] a = GlobeModel.onSphere(r, Math.toRadians(-90 + 180.0 * s / GlobeModel.MERIDIAN_PIECES), lon);
                double[] b = GlobeModel.onSphere(r, Math.toRadians(-90 + 180.0 * (s + 1) / GlobeModel.MERIDIAN_PIECES), lon);
                segment(painter, a[0], a[1], a[2], b[0], b[1], b[2], spin, LINE, colour);
            }
        }
        for (int latitude = -90 + step; latitude < 90; latitude += step) {
            Color colour = latitude == 0 ? wireMajor : wire;
            double lat = Math.toRadians(latitude);
            for (int s = 0; s < GlobeModel.PARALLEL_PIECES; s++) {
                double[] a = GlobeModel.onSphere(r, lat, 2 * Math.PI * s / GlobeModel.PARALLEL_PIECES);
                double[] b = GlobeModel.onSphere(r, lat, 2 * Math.PI * (s + 1) / GlobeModel.PARALLEL_PIECES);
                segment(painter, a[0], a[1], a[2], b[0], b[1], b[2], spin, LINE, colour);
            }
        }
    }

    /** A globe-local segment, drawn when its middle faces the viewer. */
    private void segment(Painter painter, double ax, double ay, double az, double bx, double by, double bz,
                         double spin, double width, Color colour) {
        GlobeModel.globeToWorld(ax, ay, az, spin, point);
        GlobeModel.globeToWorld(bx, by, bz, spin, other);
        double middleDepth = (depth(point) + depth(other)) / 2;
        if (middleDepth < 0) {
            painter.line(screenX(point), screenY(point), screenX(other), screenY(other), width, colour);
        }
    }

    private void orbits(Painter painter, boolean front) {
        for (int orbit = 0; orbit < GlobeModel.orbits(); orbit++) {
            for (int s = 0; s < GlobeModel.ORBIT_PIECES; s++) {
                GlobeModel.orbitToWorld(orbit, 2 * Math.PI * s / GlobeModel.ORBIT_PIECES, point);
                GlobeModel.orbitToWorld(orbit, 2 * Math.PI * (s + 1) / GlobeModel.ORBIT_PIECES, other);
                boolean inFront = (depth(point) + depth(other)) / 2 < 0;
                if (inFront == front) {
                    painter.line(screenX(point), screenY(point), screenX(other), screenY(other), LINE,
                            ScenePalette.RING);
                }
            }
        }
    }

    private void satellites(Painter painter, boolean front) {
        List<GlobeModel.Satellite> list = model.satellites();
        for (GlobeModel.Satellite satellite : list) {
            GlobeModel.orbitToWorld(satellite.orbit(), GlobeModel.satelliteAngle(satellite, time), point);
            if ((depth(point) < 0) == front) {
                painter.disc(screenX(point), screenY(point), satellite.radius() * scale, satellite.colour());
            }
        }
    }

    /** Distance along the line of sight from the globe's centre; negative is nearer. */
    private double depth(double[] p) {
        return p[1] * forwardY + p[2] * forwardZ;
    }

    private double screenX(double[] p) {
        return centreX + p[0] * scale;
    }

    private double screenY(double[] p) {
        return centreY + (p[1] * downY + p[2] * downZ) * scale;
    }
}
