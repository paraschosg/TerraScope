package com.terrascope.fx3d.map;

import com.terrascope.fx3d.kit.Materials;
import com.terrascope.fx3d.kit.Meshes;
import com.terrascope.fx3d.kit.PrismMesh;
import com.terrascope.fx3d.kit.ScenePalette;
import com.terrascope.fx3d.kit.World3D;
import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.topology.NodeRole;
import javafx.scene.Node;
import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.shape.Box;
import javafx.scene.shape.CullFace;
import javafx.scene.shape.Cylinder;
import javafx.scene.shape.MeshView;
import javafx.scene.shape.Shape3D;
import javafx.scene.shape.Sphere;
import javafx.scene.shape.TriangleMesh;
import javafx.scene.transform.Scale;
import javafx.scene.transform.Translate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * The shapes of a map in 3D. Nodes are single shapes, so that they can be picked; links, rings
 * and shadows are one mesh each; pulses are small spheres from a pool.
 *
 * <p>Lit shapes change their radius and are never scaled, because scaling changes their
 * brightness. When the map is far away, nodes and links are drawn larger than they are, so that
 * a node never gets smaller than {@value #SMALLEST_NODE_PIXELS} pixels and a link never thinner
 * than {@value #THINNEST_LINK_PIXELS}.
 */
public final class MapWorld3D {

    static final double SMALLEST_NODE_PIXELS = 2.6;
    static final double THINNEST_LINK_PIXELS = 1.1;

    /** A contact shadow reaches this many radii from the centre of its node. */
    public static final double SHADOW_REACH = 2.6;
    /** The halo of the selection has this many radii. */
    public static final double HALO_REACH = 2.0;
    /** The ground ring of the selection has this many radii. */
    public static final double SELECTION_RING_REACH = 3.2;
    /** The hover proxy is this much larger than its node. */
    public static final double HOVER_GROWTH = 1.12;
    /** The ground ring of a new host has this many radii. */
    public static final double FRESH_RING_REACH = 1.8;
    /** The hollow ground ring of a dimmed host has this many radii of the full-size host. */
    public static final double DIMMED_RING_REACH = 1.15;
    /** The hollow ground ring of a node with the {@link MapNode.Marker#RING} cue, in radii. */
    public static final double MARKER_RING_REACH = 1.8;

    private static final double FRESH_RING_BAND = 0.25;
    private static final double DIMMED_RING_BAND = 0.12;
    private static final double GROUND_RING_HALF_WIDTH = 0.8;
    private static final int GROUND_RING_PIECES = 128;
    private static final int STATUS_RING_PIECES = 24;
    private static final int HOST_DIVISIONS = 16;
    private static final int KEY_DIVISIONS = 32;
    private static final int PULSE_DIVISIONS = 8;
    private static final int LINK_COLOUR = 0;
    private static final int STRONG_LINK_COLOUR = 1;
    private static final double DECAL_LIFT = 0.05;

    private final World3D world = new World3D();
    private final Materials materials = new Materials();

    private final MeshView groundRings = decal(materials.unlit(ScenePalette.RING));
    private final MeshView shadows = decal(Materials.textured(
            Materials.radialFalloff(64, ScenePalette.SHADOW, ScenePalette.SHADOW_ALPHA)));
    private final MeshView freshRings = decal(materials.unlit(ScenePalette.ACCENT_MARK));
    private final MeshView dimmedRings = decal(materials.unlit(ScenePalette.HOST_OFFLINE));
    private final MeshView markerRings = decal(materials.unlit(ScenePalette.HOST_OFFLINE));
    private final MeshView selectionRing = decal(materials.unlit(ScenePalette.ACCENT_MARK));
    private final Scale selectionRingSize = new Scale(1, 1, 1);
    private final Translate selectionRingPlace = new Translate();
    private final MeshView beacon = decal(materials.unlit(ScenePalette.ACCENT_MARK));
    private final Scale beaconSize = new Scale(1, 1, 1);
    private final Translate beaconPlace = new Translate();
    private final Materials.Fade beaconFade = materials.fade(ScenePalette.ACCENT_MARK, ScenePalette.BEACON_ALPHA);

    private final MeshView links = new MeshView();
    private final Sphere hoverProxy = new Sphere(1, 24);
    private final Sphere halo = new Sphere(1, 32);
    private final List<Sphere> pulsePool = new ArrayList<>();

    private final Map<String, Shape3D> shapes = new HashMap<>();
    private MapPicture picture = MapPicture.empty();
    private List<MapNode> shownNodes = List.of();
    private MapNode selected;
    private MapNode hovered;
    private double nodeGrowth = 1;
    private double linkGrowth = 1;
    private double pulseRadius = Pulse.RADIUS;

    public MapWorld3D() {
        selectionRing.setMesh(Meshes.annulus(0.86, 1.0, 64));
        selectionRing.getTransforms().setAll(selectionRingPlace, selectionRingSize);
        selectionRing.setVisible(false);
        beacon.setMesh(Meshes.annulus(0.95, 1.0, 96));
        beacon.getTransforms().setAll(beaconPlace, beaconSize);
        beacon.setVisible(false);
        world.ground().getChildren().addAll(groundRings, shadows, dimmedRings, markerRings, freshRings, selectionRing, beacon);

        links.setMaterial(Materials.unlitStrip(ScenePalette.LINK, ScenePalette.LINK_ACTIVE));
        links.setCullFace(CullFace.NONE);
        links.setVisible(false);
        world.links().getChildren().add(links);

        hoverProxy.setMaterial(materials.hovered());
        hoverProxy.setMouseTransparent(true);
        hoverProxy.setVisible(false);
        world.nodes().getChildren().add(hoverProxy);

        halo.setMaterial(materials.unlit(
                ScenePalette.withAlpha(ScenePalette.ACCENT_MARK, ScenePalette.HALO_ALPHA)));
        halo.setVisible(false);
        world.translucent().getChildren().add(halo);
    }

    public World3D world() {
        return world;
    }

    /** The id of the node a picked shape stands for, or null. */
    public static String nodeIdOf(Node picked) {
        return picked != null && picked.getUserData() instanceof String id ? id : null;
    }

    /** Factor by which nodes are drawn larger than they are. */
    public double nodeGrowth() {
        return nodeGrowth;
    }

    public void show(MapPicture next) {
        boolean sameNodes = next.nodes() == shownNodes;
        picture = next;
        if (!sameNodes) {
            shownNodes = next.nodes();
            updateShapes();
            buildDecals();
            select(selected == null ? null : next.node(selected.id()).orElse(null));
            hover(hovered == null ? null : next.node(hovered.id()).orElse(null));
        }
        buildLinks();
    }

    public void select(MapNode node) {
        if (selected != null) {
            Shape3D previous = shapes.get(selected.id());
            if (previous != null) {
                previous.setMaterial(material(picture.node(selected.id()).orElse(selected), false));
            }
        }
        selected = node;
        boolean shown = node != null && shapes.containsKey(node.id());
        halo.setVisible(shown);
        selectionRing.setVisible(shown);
        if (!shown) {
            return;
        }
        shapes.get(node.id()).setMaterial(material(node, true));
        double radius = node.drawnRadius() * nodeGrowth;
        halo.setRadius(radius * HALO_REACH);
        halo.setTranslateX(node.x());
        halo.setTranslateY(-node.height());
        halo.setTranslateZ(node.z());
        selectionRingPlace.setX(node.x());
        selectionRingPlace.setY(-DECAL_LIFT);
        selectionRingPlace.setZ(node.z());
        selectionRingSize.setX(radius * SELECTION_RING_REACH);
        selectionRingSize.setZ(radius * SELECTION_RING_REACH);
    }

    public void hover(MapNode node) {
        hovered = node;
        boolean shown = node != null && shapes.containsKey(node.id());
        hoverProxy.setVisible(shown);
        if (!shown) {
            return;
        }
        double reach = node.role() == NodeRole.THIS_COMPUTER ? Math.sqrt(3) : 1;
        hoverProxy.setRadius(node.drawnRadius() * nodeGrowth * reach * HOVER_GROWTH);
        hoverProxy.setTranslateX(node.x());
        hoverProxy.setTranslateY(-node.height());
        hoverProxy.setTranslateZ(node.z());
    }

    public void pulses(double[] positions, ProtocolFamily[] families, int count) {
        while (pulsePool.size() < count) {
            Sphere pulse = new Sphere(pulseRadius, PULSE_DIVISIONS);
            pulsePool.add(pulse);
            world.pulses().getChildren().add(pulse);
        }
        for (int i = 0; i < count; i++) {
            Sphere pulse = pulsePool.get(i);
            pulse.setTranslateX(positions[3 * i]);
            pulse.setTranslateY(positions[3 * i + 1]);
            pulse.setTranslateZ(positions[3 * i + 2]);
            pulse.setMaterial(materials.unlit(ScenePalette.of(families[i])));
            if (Math.abs(pulse.getRadius() - pulseRadius) > 0.2) {
                pulse.setRadius(pulseRadius);
            }
            pulse.setVisible(true);
        }
        for (int i = count; i < pulsePool.size(); i++) {
            pulsePool.get(i).setVisible(false);
        }
    }

    public void beacon(double x, double z, double radius, double strength) {
        int step = Materials.Fade.stepOf(strength);
        beacon.setVisible(step > 0 && radius > 0);
        if (!beacon.isVisible()) {
            return;
        }
        beacon.setMaterial(beaconFade.at(strength));
        beaconPlace.setX(x);
        beaconPlace.setY(-DECAL_LIFT);
        beaconPlace.setZ(z);
        beaconSize.setX(radius);
        beaconSize.setZ(radius);
    }

    /**
     * Adapts the size of small things to how far away the map is.
     *
     * @param pixelsPerUnit pixels that one world unit covers at the pivot of the camera
     */
    public void setDetail(double pixelsPerUnit) {
        if (!(pixelsPerUnit > 0)) {
            return;
        }
        double wantedNodes = Math.max(1, SMALLEST_NODE_PIXELS / (MapNode.HOST_RADIUS * pixelsPerUnit));
        if (Math.abs(wantedNodes - nodeGrowth) > 0.06 * nodeGrowth) {
            nodeGrowth = wantedNodes;
            for (MapNode node : shownNodes) {
                size(shapes.get(node.id()), node);
            }
            buildDecals();
            select(selected);
            hover(hovered);
        }
        double wantedLinks = Math.max(1, THINNEST_LINK_PIXELS / 2 / pixelsPerUnit / MapLink.RADIUS);
        if (wantedLinks > linkGrowth * 1.25 || wantedLinks < linkGrowth * 0.8) {
            linkGrowth = wantedLinks;
            buildLinks();
        }
        pulseRadius = Math.max(Pulse.RADIUS, 1.7 / pixelsPerUnit);
    }

    /** Lets go of every shape. */
    public void clear() {
        shapes.clear();
        pulsePool.clear();
        shownNodes = List.of();
        picture = MapPicture.empty();
        selected = null;
        hovered = null;
        world.root().getChildren().clear();
    }

    private void updateShapes() {
        Map<String, MapNode> wanted = new HashMap<>();
        for (MapNode node : shownNodes) {
            wanted.put(node.id(), node);
        }
        Iterator<Map.Entry<String, Shape3D>> existing = shapes.entrySet().iterator();
        while (existing.hasNext()) {
            Map.Entry<String, Shape3D> entry = existing.next();
            MapNode node = wanted.get(entry.getKey());
            if (node == null || !kindMatches(node, entry.getValue())) {
                world.nodes().getChildren().remove(entry.getValue());
                existing.remove();
            }
        }
        for (MapNode node : shownNodes) {
            Shape3D shape = shapes.get(node.id());
            if (shape == null) {
                shape = isBox(node) ? new Box()
                        : node.marker() == MapNode.Marker.TRIANGLE ? new Cylinder(1, 1, 3)
                        : new Sphere(1, node.key() ? KEY_DIVISIONS : HOST_DIVISIONS);
                shape.setUserData(node.id());
                shapes.put(node.id(), shape);
                world.nodes().getChildren().add(shape);
            }
            size(shape, node);
            shape.setTranslateX(node.x());
            shape.setTranslateY(-node.height());
            shape.setTranslateZ(node.z());
            PhongMaterial material = material(node, false);
            if (shape.getMaterial() != material) {
                shape.setMaterial(material);
            }
        }
    }

    private void size(Shape3D shape, MapNode node) {
        double radius = node.drawnRadius() * nodeGrowth;
        if (shape instanceof Sphere sphere) {
            if (sphere.getRadius() != radius) {
                sphere.setRadius(radius);
            }
        } else if (shape instanceof Cylinder prism && prism.getRadius() != radius * 1.25) {
            prism.setRadius(radius * 1.25);
            prism.setHeight(radius * 1.8);
        } else if (shape instanceof Box box && box.getWidth() != 2 * radius) {
            box.setWidth(2 * radius);
            box.setHeight(2 * radius);
            box.setDepth(2 * radius);
        }
    }

    private void buildDecals() {
        List<Double> rings = picture.rings();
        double[] zero = new double[rings.size()];
        double[] outer = new double[rings.size()];
        double[] band = new double[rings.size()];
        for (int i = 0; i < rings.size(); i++) {
            outer[i] = rings.get(i) + GROUND_RING_HALF_WIDTH;
            band[i] = 2 * GROUND_RING_HALF_WIDTH / outer[i];
        }
        fill(groundRings, rings.isEmpty() ? null : Meshes.rings(zero, zero, outer, band, GROUND_RING_PIECES, 0));

        int count = shownNodes.size();
        double[] x = new double[count];
        double[] z = new double[count];
        double[] half = new double[count];
        List<MapNode> fresh = new ArrayList<>();
        List<MapNode> dimmed = new ArrayList<>();
        List<MapNode> ringed = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            MapNode node = shownNodes.get(i);
            x[i] = node.x();
            z[i] = node.z();
            half[i] = node.drawnRadius() * nodeGrowth * SHADOW_REACH;
            if (node.fresh()) {
                fresh.add(node);
            } else if (node.dimmed()) {
                dimmed.add(node);
            } else if (node.marker() == MapNode.Marker.RING) {
                ringed.add(node);
            }
        }
        fill(shadows, count == 0 ? null : Meshes.groundQuads(x, z, half));
        fill(freshRings, statusRings(fresh, FRESH_RING_REACH, FRESH_RING_BAND));
        fill(dimmedRings, statusRings(dimmed, DIMMED_RING_REACH, DIMMED_RING_BAND));
        fill(markerRings, statusRings(ringed, MARKER_RING_REACH, DIMMED_RING_BAND));
    }

    private TriangleMesh statusRings(List<MapNode> nodes, double reach, double band) {
        if (nodes.isEmpty()) {
            return null;
        }
        double[] x = new double[nodes.size()];
        double[] z = new double[nodes.size()];
        double[] outer = new double[nodes.size()];
        double[] bands = new double[nodes.size()];
        for (int i = 0; i < nodes.size(); i++) {
            MapNode node = nodes.get(i);
            x[i] = node.x();
            z[i] = node.z();
            outer[i] = node.radius() * nodeGrowth * reach;
            bands[i] = band;
        }
        return Meshes.rings(x, z, outer, bands, STATUS_RING_PIECES, DECAL_LIFT);
    }

    private void buildLinks() {
        PrismMesh mesh = new PrismMesh(3, 2);
        for (MapLink link : picture.links()) {
            MapNode from = picture.node(link.fromId()).orElseThrow();
            MapNode to = picture.node(link.toId()).orElseThrow();
            double radius = (link.strong() ? MapLink.STRONG_RADIUS : MapLink.RADIUS) * linkGrowth;
            mesh.add(from.x(), -from.height(), from.z(), to.x(), -to.height(), to.z(),
                    radius, link.strong() ? STRONG_LINK_COLOUR : LINK_COLOUR);
        }
        fill(links, mesh.segments() == 0 ? null : mesh.build());
    }

    private PhongMaterial material(MapNode node, boolean chosen) {
        Color colour = colourOf(node);
        if (chosen) {
            return materials.selected(colour);
        }
        return node.dimmed() ? materials.matte(colour) : materials.lit(colour);
    }

    /** The colour of a node by role and state. */
    public static Color colourOf(MapNode node) {
        if (node.look() != null) {
            return node.look().ink();
        }
        return switch (node.role()) {
            case GATEWAY, GROUP -> ScenePalette.GATEWAY;
            case THIS_COMPUTER -> ScenePalette.THIS_COMPUTER;
            case HOST -> switch (node.status()) {
                case ONLINE -> ScenePalette.HOST_ONLINE;
                case NEW -> ScenePalette.HOST_NEW;
                case OFFLINE, UNKNOWN -> ScenePalette.HOST_OFFLINE;
            };
        };
    }

    private static boolean kindMatches(MapNode node, Shape3D shape) {
        if (isBox(node)) {
            return shape instanceof Box;
        }
        return node.marker() == MapNode.Marker.TRIANGLE ? shape instanceof Cylinder : shape instanceof Sphere;
    }

    private static boolean isBox(MapNode node) {
        return node.role() == NodeRole.THIS_COMPUTER;
    }

    private static MeshView decal(PhongMaterial material) {
        MeshView view = new MeshView();
        view.setMaterial(material);
        view.setCullFace(CullFace.NONE);
        view.setVisible(false);
        return view;
    }

    private static void fill(MeshView view, TriangleMesh mesh) {
        view.setVisible(mesh != null);
        if (mesh != null) {
            view.setMesh(mesh);
        }
    }
}
