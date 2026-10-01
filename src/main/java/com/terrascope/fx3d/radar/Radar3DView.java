package com.terrascope.fx3d.radar;

import com.terrascope.fx3d.kit.LabelFont;
import com.terrascope.fx3d.kit.LabelPlanner;
import com.terrascope.fx3d.kit.LabelRequest;
import com.terrascope.fx3d.kit.LabelStyle;
import com.terrascope.fx3d.kit.Materials;
import com.terrascope.fx3d.kit.Meshes;
import com.terrascope.fx3d.kit.Motion;
import com.terrascope.fx3d.kit.OrbitCamera;
import com.terrascope.fx3d.kit.PinholeProjection;
import com.terrascope.fx3d.kit.PointerTracker;
import com.terrascope.fx3d.kit.PrismMesh;
import com.terrascope.fx3d.kit.ScenePalette;
import com.terrascope.fx3d.kit.Stage3D;
import com.terrascope.fx3d.kit.World3D;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.shape.CullFace;
import javafx.scene.shape.MeshView;
import javafx.scene.shape.Sphere;
import javafx.scene.shape.TriangleMesh;
import javafx.scene.transform.Rotate;
import javafx.scene.transform.Scale;
import javafx.scene.transform.Translate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The radar in 3D: a tilted disc with range rings, spokes and the progress arc on its rim, the
 * sweep, blips on stems, ripples. Everything on the ground is painted in order without depth test;
 * the selection halo is the one translucent shape, painted last.
 */
public final class Radar3DView implements RadarView, PointerTracker.Listener {

    static final double YAW = -20;
    static final double PITCH = -42;

    private static final double RING_HALF_WIDTH = 0.8;
    private static final double RIM_HALF_WIDTH = 1.6;
    private static final double ARC_INNER = 394;
    private static final double SPOKE_HALF_DEGREES = 0.1;
    private static final double SPOKE_FROM = 0.06;
    private static final double EDGE_DEGREES = 0.35;
    private static final int BLIP_DIVISIONS = 16;
    private static final double STEM_RADIUS = 0.6;
    private static final double SMALLEST_BLIP_PIXELS = 2.6;
    private static final double HALO_REACH = 2.0;
    private static final double SELECTION_RING_REACH = 3.2;
    private static final double HOVER_GROWTH = 1.12;
    private static final double WIDTH_SHARE = 0.94;
    private static final double HEIGHT_SHARE = 0.86;

    private final World3D world = new World3D();
    private final Materials materials = new Materials();
    private final OrbitCamera camera = new OrbitCamera(YAW, PITCH, 1600);
    private final LabelFont font = new LabelFont();
    private final LabelPlanner planner = new LabelPlanner(font);
    private final PinholeProjection projection = new PinholeProjection();
    private final Stage3D stage;
    private final PointerTracker tracker;

    private final MeshView arc = decal(materials.unlit(ScenePalette.ACCENT_MARK));
    private final Group sweep = new Group();
    private final Rotate sweepTurn = new Rotate(0, Rotate.Y_AXIS);
    private final MeshView[] ripples = new MeshView[RadarModel.RIPPLES];
    private final Translate[] ripplePlaces = new Translate[RadarModel.RIPPLES];
    private final Scale[] rippleSizes = new Scale[RadarModel.RIPPLES];
    private final Materials.Fade rippleFade = materials.fade(ScenePalette.ACCENT_MARK, ScenePalette.RIPPLE_ALPHA);
    private final RadarModel.Blip[] rippling = new RadarModel.Blip[RadarModel.RIPPLES];
    private final MeshView selectionRing = decal(materials.unlit(ScenePalette.ACCENT_MARK));
    private final Translate selectionRingPlace = new Translate();
    private final Scale selectionRingSize = new Scale(1, 1, 1);
    private final Sphere halo = new Sphere(1, 32);
    private final Sphere hoverProxy = new Sphere(1, 24);
    private final TriangleMesh stemMesh = new PrismMesh(3, 1).add(0, 0, 0, 0, -1, 0, STEM_RADIUS, 0).build();
    private final PhongMaterial stemMaterial = materials.unlit(ScenePalette.RADAR_STEM);
    private final Map<Integer, BlipShape> shapes = new HashMap<>();

    private Pointer pointer;
    private long drawnVersion = -1;
    private String drawnHover;
    private double drawnProgress = -1;
    private double growth = 1;
    private List<LabelRequest> labels = List.of();

    private final class BlipShape {
        final Group group = new Group();
        final MeshView stem = new MeshView(stemMesh);
        final Scale stemHeight = new Scale(1, RadarModel.STEM, 1);
        final Sphere sphere = new Sphere(1, BLIP_DIVISIONS);
        double shownGrowth = -1;

        BlipShape(RadarModel.Blip blip) {
            stem.setMaterial(stemMaterial);
            stem.setCullFace(CullFace.NONE);
            stem.getTransforms().setAll(stemHeight);
            stem.setMouseTransparent(true);
            sphere.setUserData(blip.key());
            group.getChildren().addAll(stem, sphere);
            group.setTranslateX(blip.x());
            group.setTranslateZ(blip.z());
        }

        void size(RadarModel.Blip blip, double grown) {
            if (grown == shownGrowth) {
                return;
            }
            shownGrowth = grown;
            boolean visible = grown > 0.02;
            group.setVisible(visible);
            if (!visible) {
                return;
            }
            double radius = blip.radius() * growth * grown;
            sphere.setRadius(radius);
            sphere.setTranslateY(-(RadarModel.STEM * grown + radius));
            stemHeight.setY(RadarModel.STEM * grown);
        }
    }

    public Radar3DView() {
        stage = new Stage3D(world, camera, font, this::fit);
        tracker = new PointerTracker(stage.host().subScene(), this);
        buildGround();

        Sphere hub = new Sphere(RadarModel.HUB_RADIUS, 32);
        hub.setMaterial(materials.lit(ScenePalette.GATEWAY));
        hub.setTranslateY(-RadarModel.HUB_RADIUS);
        hub.setMouseTransparent(true);
        hoverProxy.setMaterial(materials.hovered());
        hoverProxy.setMouseTransparent(true);
        hoverProxy.setVisible(false);
        world.nodes().getChildren().addAll(hub, hoverProxy);

        halo.setMaterial(materials.unlit(ScenePalette.withAlpha(ScenePalette.ACCENT_MARK, ScenePalette.HALO_ALPHA)));
        halo.setVisible(false);
        world.translucent().getChildren().add(halo);
    }

    @Override
    public Region content() {
        return stage;
    }

    @Override
    public void setRenderScale(double scale) {
        stage.host().setRenderScale(scale);
    }

    @Override
    public void dispose() {
        tracker.close();
        pointer = null;
        stage.labels().show(List.of());
        stage.host().subScene().setCamera(null);
        shapes.clear();
        world.root().getChildren().clear();
    }

    @Override
    public void listen(Pointer listener) {
        pointer = listener;
    }

    @Override
    public boolean animating(RadarModel model, double time, Motion motion) {
        return motion == Motion.FULL && (model.scanning() || model.settling(time));
    }

    @Override
    public void draw(RadarModel model, double time, Motion motion, String hoveredKey) {
        boolean full = motion == Motion.FULL;
        boolean changed = model.version() != drawnVersion || !java.util.Objects.equals(hoveredKey, drawnHover);
        if (model.progress() != drawnProgress) {
            drawnProgress = model.progress();
            double sweepOfArc = model.progress() * 2 * Math.PI;
            arc.setVisible(sweepOfArc > 1e-4);
            if (arc.isVisible()) {
                int pieces = Math.max(2, (int) Math.ceil(sweepOfArc / (2 * Math.PI) * 180));
                arc.setMesh(Meshes.sector(ARC_INNER, RadarModel.DISC_RADIUS,
                        meshAngle(0), meshAngle(sweepOfArc), pieces));
            }
        }
        boolean sweeping = full && model.scanning();
        sweep.setVisible(sweeping);
        if (sweeping) {
            sweepTurn.setAngle(Math.toDegrees(RadarModel.sweepBearing(time)));
        }
        if (changed) {
            drawnVersion = model.version();
            drawnHover = hoveredKey;
            syncShapes(model);
        }
        for (RadarModel.Blip blip : model.blips()) {
            shapes.get(blip.slot()).size(blip, full ? blip.growth(time) : 1);
        }
        int count = full ? model.ripples(time, rippling) : 0;
        for (int i = 0; i < ripples.length; i++) {
            boolean shown = i < count;
            ripples[i].setVisible(shown);
            if (!shown) {
                continue;
            }
            RadarModel.Blip blip = rippling[i];
            double run = Math.clamp((time - blip.foundAt()) / RadarModel.RIPPLE_SECONDS, 0.0, 1.0);
            double radius = RadarModel.RIPPLE_FROM + (RadarModel.RIPPLE_TO - RadarModel.RIPPLE_FROM) * run;
            ripplePlaces[i].setX(blip.x());
            ripplePlaces[i].setZ(blip.z());
            rippleSizes[i].setX(radius);
            rippleSizes[i].setZ(radius);
            ripples[i].setMaterial(rippleFade.at(1 - run));
        }
        if (changed) {
            placeMarks(model, hoveredKey);
            labels = requests(model, hoveredKey);
            placeLabels();
        }
    }

    @Override
    public void rests(double x, double y, Node picked) {
        if (pointer != null) {
            pointer.hovered(keyOf(picked));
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
            pointer.clicked(keyOf(picked));
        }
    }

    @Override
    public void dragged(double right, double down) {
    }

    @Override
    public boolean scrolled(double notches) {
        return false;
    }

    /** Angle of a mesh made by {@link Meshes} for a bearing: meshes count from +x towards +z. */
    static double meshAngle(double bearing) {
        return Math.PI / 2 - bearing;
    }

    private void buildGround() {
        MeshView disc = decal(materials.unlit(ScenePalette.RADAR_DISC));
        disc.setMesh(Meshes.sector(0, RadarModel.DISC_RADIUS, 0, 2 * Math.PI, 128));
        disc.setVisible(true);

        double[] zero = new double[RadarModel.RINGS - 1];
        double[] outer = new double[RadarModel.RINGS - 1];
        double[] band = new double[RadarModel.RINGS - 1];
        for (int i = 0; i < RadarModel.RINGS - 1; i++) {
            outer[i] = RadarModel.DISC_RADIUS * (i + 1) / RadarModel.RINGS + RING_HALF_WIDTH;
            band[i] = 2 * RING_HALF_WIDTH / outer[i];
        }
        MeshView rings = decal(materials.unlit(ScenePalette.RING));
        rings.setMesh(Meshes.rings(zero, zero, outer, band, 160, 0));
        rings.setVisible(true);

        MeshView rim = decal(materials.unlit(ScenePalette.RADAR_RIM));
        rim.setMesh(Meshes.annulus(RadarModel.DISC_RADIUS - RIM_HALF_WIDTH, RadarModel.DISC_RADIUS + RIM_HALF_WIDTH, 192));
        rim.setVisible(true);

        Group spokes = new Group();
        for (int i = 0; i < 12; i++) {
            double bearing = Math.toRadians(i * 30);
            MeshView spoke = decal(materials.unlit(ScenePalette.RING));
            spoke.setMesh(Meshes.sector(RadarModel.DISC_RADIUS * SPOKE_FROM, RadarModel.DISC_RADIUS,
                    meshAngle(bearing) - Math.toRadians(SPOKE_HALF_DEGREES),
                    meshAngle(bearing) + Math.toRadians(SPOKE_HALF_DEGREES), 1));
            spoke.setVisible(true);
            spokes.getChildren().add(spoke);
        }

        MeshView wedge = decal(Materials.textured(Materials.ramp(256, ScenePalette.SWEEP, ScenePalette.SWEEP_ALPHA)));
        wedge.setMesh(Meshes.sector(0, RadarModel.DISC_RADIUS,
                meshAngle(-Math.toRadians(RadarModel.SWEEP_DEGREES)), meshAngle(0), 48));
        wedge.setVisible(true);
        MeshView edge = decal(materials.unlit(ScenePalette.SWEEP));
        edge.setMesh(Meshes.sector(0, RadarModel.DISC_RADIUS,
                meshAngle(-Math.toRadians(EDGE_DEGREES)), meshAngle(0), 1));
        edge.setVisible(true);
        sweep.getChildren().addAll(wedge, edge);
        sweep.getTransforms().setAll(sweepTurn);
        sweep.setVisible(false);

        world.ground().getChildren().addAll(disc, rings, spokes, arc, rim, sweep);
        for (int i = 0; i < ripples.length; i++) {
            ripples[i] = decal(rippleFade.at(1));
            ripples[i].setMesh(Meshes.annulus(0.9, 1.0, 48));
            ripplePlaces[i] = new Translate();
            rippleSizes[i] = new Scale(1, 1, 1);
            ripples[i].getTransforms().setAll(ripplePlaces[i], rippleSizes[i]);
            world.ground().getChildren().add(ripples[i]);
        }
        selectionRing.setMesh(Meshes.annulus(0.86, 1.0, 64));
        selectionRing.getTransforms().setAll(selectionRingPlace, selectionRingSize);
        world.ground().getChildren().add(selectionRing);
    }

    private void syncShapes(RadarModel model) {
        List<Integer> present = new ArrayList<>();
        for (RadarModel.Blip blip : model.blips()) {
            present.add(blip.slot());
            BlipShape shape = shapes.get(blip.slot());
            if (shape == null) {
                shape = new BlipShape(blip);
                shapes.put(blip.slot(), shape);
                world.nodes().getChildren().add(shape.group);
            }
            shape.shownGrowth = -1;
            RadarModel.Blip selected = model.selected();
            Color colour = blip.fresh() ? ScenePalette.HOST_NEW : ScenePalette.HOST_ONLINE;
            boolean chosen = selected != null && selected.slot() == blip.slot();
            PhongMaterial material = chosen ? materials.selected(colour) : materials.lit(colour);
            if (shape.sphere.getMaterial() != material) {
                shape.sphere.setMaterial(material);
            }
        }
        shapes.entrySet().removeIf(entry -> {
            if (present.contains(entry.getKey())) {
                return false;
            }
            world.nodes().getChildren().remove(entry.getValue().group);
            return true;
        });
    }

    private void placeMarks(RadarModel model, String hoveredKey) {
        RadarModel.Blip selected = model.selected();
        halo.setVisible(selected != null);
        selectionRing.setVisible(selected != null);
        if (selected != null) {
            double radius = selected.radius() * growth;
            halo.setRadius(radius * HALO_REACH);
            halo.setTranslateX(selected.x());
            halo.setTranslateY(-(RadarModel.STEM + radius));
            halo.setTranslateZ(selected.z());
            selectionRingPlace.setX(selected.x());
            selectionRingPlace.setZ(selected.z());
            selectionRingSize.setX(radius * SELECTION_RING_REACH);
            selectionRingSize.setZ(radius * SELECTION_RING_REACH);
        }
        RadarModel.Blip hovered = model.blipByKey(hoveredKey);
        hoverProxy.setVisible(hovered != null);
        if (hovered != null) {
            double radius = hovered.radius() * growth * HOVER_GROWTH;
            hoverProxy.setRadius(radius);
            hoverProxy.setTranslateX(hovered.x());
            hoverProxy.setTranslateY(-(RadarModel.STEM + hovered.radius() * growth));
            hoverProxy.setTranslateZ(hovered.z());
        }
    }

    static List<LabelRequest> requests(RadarModel model, String hoveredKey) {
        List<LabelRequest> requests = new ArrayList<>(2);
        RadarModel.Blip hovered = model.blipByKey(hoveredKey);
        RadarModel.Blip selected = model.selected();
        if (hovered != null) {
            requests.add(request(hovered, LabelRequest.HOVERED));
        }
        if (selected != null && selected != hovered) {
            requests.add(request(selected, LabelRequest.SELECTED));
        }
        return requests;
    }

    private static LabelRequest request(RadarModel.Blip blip, int priority) {
        return new LabelRequest(blip.key(), blip.text(), LabelStyle.ACCENT, priority, true,
                blip.x(), -(RadarModel.STEM + blip.radius()), blip.z(), blip.radius());
    }

    private void fit() {
        double width = stage.getWidth();
        double height = stage.getHeight();
        if (!(width > 0) || !(height > 0)) {
            return;
        }
        camera.setDistanceLimits(1, 100_000);
        double distance = OrbitCamera.distanceToFit(RadarModel.DISC_RADIUS, width, height);
        double right = 0;
        double down = 0;
        for (int pass = 0; pass < 4; pass++) {
            camera.moveTo(new OrbitCamera.Pose(YAW, PITCH, distance, 0, 0, 0), 0);
            camera.setShift(right, down);
            projection.update(camera.camera(), width, height);
            double[] bounds = discBounds();
            double factor = Math.max((bounds[2] - bounds[0]) / (WIDTH_SHARE * width),
                    (bounds[3] - bounds[1]) / (HEIGHT_SHARE * height));
            double pixelsPerUnit = camera.pixelsPerUnit(height);
            right += ((bounds[0] + bounds[2]) / 2 - width / 2) / pixelsPerUnit;
            down += ((bounds[1] + bounds[3]) / 2 - height / 2) / pixelsPerUnit;
            distance *= factor;
        }
        camera.moveTo(new OrbitCamera.Pose(YAW, PITCH, distance, 0, 0, 0), 0);
        camera.setShift(right, down);
        camera.setClip(Math.max(1, distance * 0.05), distance * 4);
        projection.update(camera.camera(), width, height);
        double pixelsPerUnit = camera.pixelsPerUnit(height);
        double wanted = Math.max(1, SMALLEST_BLIP_PIXELS / (6 * pixelsPerUnit));
        if (wanted != growth) {
            growth = wanted;
            shapes.values().forEach(shape -> shape.shownGrowth = -1);
        }
        placeLabels();
    }

    /** Left, top, right and bottom pixel of the rim and of blips standing on it, as the camera sees them now. */
    private double[] discBounds() {
        double[] bounds = {Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (int i = 0; i < 72; i++) {
            double bearing = 2 * Math.PI * i / 72;
            double x = Math.sin(bearing) * RadarModel.DISC_RADIUS;
            double z = Math.cos(bearing) * RadarModel.DISC_RADIUS;
            for (double y : new double[] {0, -(RadarModel.STEM + 2 * 12)}) {
                if (projection.project(x, y, z)) {
                    bounds[0] = Math.min(bounds[0], projection.screenX());
                    bounds[1] = Math.min(bounds[1], projection.screenY());
                    bounds[2] = Math.max(bounds[2], projection.screenX());
                    bounds[3] = Math.max(bounds[3], projection.screenY());
                }
            }
        }
        return bounds;
    }

    private void placeLabels() {
        double width = stage.getWidth();
        double height = stage.getHeight();
        if (!(width > 0) || !(height > 0)) {
            return;
        }
        stage.labels().show(planner.plan(labels, projection, width, height, LabelPlanner.budgetFor(width, height)));
    }

    private static String keyOf(Node picked) {
        return picked != null && picked.getUserData() instanceof String key ? key : null;
    }

    private static MeshView decal(PhongMaterial material) {
        MeshView view = new MeshView();
        view.setMaterial(material);
        view.setCullFace(CullFace.NONE);
        view.setMouseTransparent(true);
        view.setVisible(false);
        return view;
    }
}
