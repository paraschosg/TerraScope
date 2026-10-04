package com.terrascope.fx3d.map;

import com.terrascope.fx3d.kit.Painter;
import com.terrascope.fx3d.kit.PlacedLabel;
import com.terrascope.fx3d.kit.Projection;
import com.terrascope.fx3d.kit.ScenePalette;
import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.topology.NodeRole;
import javafx.scene.paint.Color;

import java.util.List;

/**
 * The map seen from straight above, drawn with a {@link Painter}: the same layout, colours,
 * shape cues, selection and labels as the 3D view, without light and shadow.
 */
public final class MapFlatDrawing {

    /** A node is never drawn smaller than this radius, in pixels. */
    public static final double SMALLEST_NODE_PIXELS = 2.6;

    private static final double HAIRLINE = 1;
    private static final double STRONG_LINK = 2;
    private static final double STATUS_RING = 1.5;
    private static final double SELECTION_RING = 2;

    private final Color hairline;
    private final Color link;
    private final Color strongLink;

    /** @param highContrast true = hairlines and links in the darkest grey, for a Windows contrast theme */
    public MapFlatDrawing(boolean highContrast) {
        this.hairline = highContrast ? ScenePalette.CONTRAST_HAIRLINE : ScenePalette.RING;
        this.link = highContrast ? ScenePalette.CONTRAST_HAIRLINE : ScenePalette.LINK;
        this.strongLink = highContrast ? ScenePalette.CONTRAST_HAIRLINE : ScenePalette.LINK_ACTIVE;
    }

    /** Everything that holds still: rings, links, nodes with their cues, selection, hover and labels. */
    public void still(Painter painter, Projection projection, MapPicture picture,
                      MapNode selected, MapNode hovered, List<PlacedLabel> labels) {
        projection.project(0, 0, 0);
        double centreX = projection.screenX();
        double centreY = projection.screenY();
        double scale = projection.pixelsPerUnit();
        for (double ring : picture.rings()) {
            painter.ring(centreX, centreY, ring * scale, HAIRLINE, hairline);
        }
        for (MapLink each : picture.links()) {
            MapNode from = picture.node(each.fromId()).orElseThrow();
            MapNode to = picture.node(each.toId()).orElseThrow();
            projection.project(from.x(), 0, from.z());
            double fromX = projection.screenX();
            double fromY = projection.screenY();
            projection.project(to.x(), 0, to.z());
            painter.line(fromX, fromY, projection.screenX(), projection.screenY(),
                    each.strong() ? STRONG_LINK : HAIRLINE, each.strong() ? strongLink : link);
        }
        if (selected != null) {
            projection.project(selected.x(), 0, selected.z());
            double radius = pixelRadius(selected, scale);
            painter.disc(projection.screenX(), projection.screenY(), radius * MapWorld3D.HALO_REACH,
                    ScenePalette.withAlpha(ScenePalette.ACCENT_MARK, ScenePalette.HALO_ALPHA));
            painter.ring(projection.screenX(), projection.screenY(), radius * MapWorld3D.SELECTION_RING_REACH,
                    SELECTION_RING, ScenePalette.ACCENT_MARK);
        }
        for (MapNode node : picture.nodes()) {
            projection.project(node.x(), 0, node.z());
            node(painter, node, projection.screenX(), projection.screenY(), scale);
        }
        if (hovered != null) {
            projection.project(hovered.x(), 0, hovered.z());
            painter.disc(projection.screenX(), projection.screenY(),
                    pixelRadius(hovered, scale) * MapWorld3D.HOVER_GROWTH, ScenePalette.ACCENT_MARK);
        }
        for (int i = labels.size() - 1; i >= 0; i--) {
            painter.label(labels.get(i));
        }
    }

    /** Everything that moves: the beacon and the pulses. */
    public void moving(Painter painter, Projection projection,
                       double[] pulsePositions, ProtocolFamily[] pulseFamilies, int pulses,
                       double beaconX, double beaconZ, double beaconRadius, double beaconStrength) {
        double scale = projection.pixelsPerUnit();
        if (beaconStrength > 0 && beaconRadius > 0) {
            projection.project(beaconX, 0, beaconZ);
            painter.ring(projection.screenX(), projection.screenY(), beaconRadius * scale, SELECTION_RING,
                    ScenePalette.withAlpha(ScenePalette.ACCENT_MARK, ScenePalette.BEACON_ALPHA * beaconStrength));
        }
        double radius = Math.max(Pulse.RADIUS * scale, 1.7);
        for (int i = 0; i < pulses; i++) {
            projection.project(pulsePositions[3 * i], 0, pulsePositions[3 * i + 2]);
            painter.disc(projection.screenX(), projection.screenY(), radius, ScenePalette.of(pulseFamilies[i]));
        }
    }

    /** The radius a node is drawn with, in pixels. */
    public static double pixelRadius(MapNode node, double pixelsPerUnit) {
        return Math.max(node.drawnRadius() * pixelsPerUnit, SMALLEST_NODE_PIXELS);
    }

    private static void node(Painter painter, MapNode node, double x, double y, double scale) {
        double radius = pixelRadius(node, scale);
        if (node.fresh()) {
            painter.ring(x, y, radius * MapWorld3D.FRESH_RING_REACH, STATUS_RING, ScenePalette.ACCENT_MARK);
        } else if (node.dimmed()) {
            painter.ring(x, y, Math.max(node.radius() * scale, SMALLEST_NODE_PIXELS / MapNode.DIMMED)
                    * MapWorld3D.DIMMED_RING_REACH, HAIRLINE, ScenePalette.HOST_OFFLINE);
        } else if (node.marker() == MapNode.Marker.RING) {
            painter.ring(x, y, radius * MapWorld3D.MARKER_RING_REACH, STATUS_RING, MapWorld3D.colourOf(node));
        }
        Color colour = MapWorld3D.colourOf(node);
        if (node.role() == NodeRole.THIS_COMPUTER) {
            painter.square(x, y, radius, colour);
        } else if (node.marker() == MapNode.Marker.TRIANGLE) {
            painter.triangle(x, y, radius * 1.25, colour);
        } else {
            painter.disc(x, y, radius, colour);
        }
    }
}
