package com.terrascope.fx3d.hero;

import com.terrascope.fx3d.kit.LabelFont;
import com.terrascope.fx3d.kit.Materials;
import com.terrascope.fx3d.kit.OrbitCamera;
import com.terrascope.fx3d.kit.PrismMesh;
import com.terrascope.fx3d.kit.ScenePalette;
import com.terrascope.fx3d.kit.Stage3D;
import com.terrascope.fx3d.kit.World3D;
import javafx.geometry.Point3D;
import javafx.scene.AmbientLight;
import javafx.scene.DirectionalLight;
import javafx.scene.Group;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.shape.CullFace;
import javafx.scene.shape.MeshView;
import javafx.scene.shape.Sphere;
import javafx.scene.shape.TriangleMesh;
import javafx.scene.transform.Rotate;

import java.util.ArrayList;
import java.util.List;

/**
 * The globe in 3D: an opaque core under its own soft lights, the graticule and the arcs as one
 * mesh each, hosts and satellites as spheres, the orbits as tubes. Mouse-transparent.
 */
public final class Globe3DView implements GlobeView {

    static final double WIRE_RADIUS = 0.55;
    static final double ARC_RADIUS = 0.9;
    static final double ORBIT_TUBE_RADIUS = 0.7;
    static final int CORE_DIVISIONS = 48;
    static final int HOST_DIVISIONS = 12;
    static final int SATELLITE_DIVISIONS = 16;

    private final World3D world = new World3D();
    private final Materials materials = new Materials();
    private final OrbitCamera camera = new OrbitCamera(0, PITCH, 1200);
    private final Stage3D stage;
    private final Rotate spin = new Rotate(0, Rotate.Y_AXIS);
    private final GlobeModel model;
    private final List<Sphere> satellites = new ArrayList<>();
    private final TriangleMesh graticule;
    private final TriangleMesh arcs;
    private final TriangleMesh orbits;
    private final Sphere core = new Sphere(GlobeModel.CORE_RADIUS, CORE_DIVISIONS);

    public Globe3DView(GlobeModel model) {
        this.model = model;
        this.stage = new Stage3D(world, camera, new LabelFont(), this::fit);
        stage.setMouseTransparent(true);

        core.setMaterial(materials.matte(ScenePalette.GLOBE_CORE));
        AmbientLight coreAmbient = new AmbientLight(ScenePalette.GLOBE_LIGHT_AMBIENT);
        DirectionalLight coreKey = new DirectionalLight(ScenePalette.GLOBE_LIGHT_KEY);
        coreKey.setDirection(new Point3D(0.45, 0.80, 0.40));
        coreAmbient.getScope().add(core);
        coreKey.getScope().add(core);
        world.ambientLight().getExclusionScope().add(core);
        world.keyLight().getExclusionScope().add(core);
        world.fillLight().getExclusionScope().add(core);
        world.root().getChildren().addAll(0, List.of(coreAmbient, coreKey));

        Group globe = new Group();
        globe.getTransforms().setAll(new Rotate(GlobeModel.TILT_DEGREES, Rotate.Z_AXIS), spin);
        graticule = graticule();
        MeshView wire = unlitMesh(graticule, Materials.unlitStrip(ScenePalette.GLOBE_WIRE_MAJOR, ScenePalette.GLOBE_WIRE));
        arcs = arcs(model);
        MeshView arcView = unlitMesh(arcs, Materials.unlitStrip(ScenePalette.ACCENT_MARK, ScenePalette.HOST_ONLINE,
                ScenePalette.GATEWAY));
        globe.getChildren().addAll(core, wire, arcView);
        for (GlobeModel.Host host : model.hosts()) {
            Sphere sphere = new Sphere(host.radius(), HOST_DIVISIONS);
            sphere.setMaterial(materials.lit(host.colour()));
            sphere.setTranslateX(host.x());
            sphere.setTranslateY(host.y());
            sphere.setTranslateZ(host.z());
            globe.getChildren().add(sphere);
        }
        world.nodes().getChildren().add(globe);

        PrismMesh orbitMesh = new PrismMesh(3, 1);
        List<Group> orbitGroups = new ArrayList<>();
        for (int orbit = 0; orbit < GlobeModel.orbits(); orbit++) {
            Group group = new Group();
            group.getTransforms().setAll(new Rotate(GlobeModel.orbitTiltZ(orbit), Rotate.Z_AXIS),
                    new Rotate(GlobeModel.orbitTiltX(orbit) - 90, Rotate.X_AXIS));
            PrismMesh tube = new PrismMesh(3, 1).addCircle(GlobeModel.orbitRadius(orbit), GlobeModel.ORBIT_PIECES,
                    ORBIT_TUBE_RADIUS, 0);
            group.getChildren().add(unlitMesh(tube.build(), Materials.unlitStrip(ScenePalette.RING)));
            orbitMesh.addCircle(GlobeModel.orbitRadius(orbit), GlobeModel.ORBIT_PIECES, ORBIT_TUBE_RADIUS, 0);
            orbitGroups.add(group);
            world.nodes().getChildren().add(group);
        }
        orbits = orbitMesh.build();
        for (GlobeModel.Satellite satellite : model.satellites()) {
            Sphere sphere = new Sphere(satellite.radius(), SATELLITE_DIVISIONS);
            sphere.setMaterial(materials.lit(satellite.colour()));
            satellites.add(sphere);
            orbitGroups.get(satellite.orbit()).getChildren().add(sphere);
        }
        draw(0);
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
        stage.host().subScene().setCamera(null);
        satellites.clear();
        world.root().getChildren().clear();
    }

    @Override
    public void draw(double time) {
        spin.setAngle(GlobeModel.spin(time));
        List<GlobeModel.Satellite> list = model.satellites();
        for (int i = 0; i < satellites.size(); i++) {
            GlobeModel.Satellite satellite = list.get(i);
            double angle = GlobeModel.satelliteAngle(satellite, time);
            double radius = GlobeModel.orbitRadius(satellite.orbit());
            satellites.get(i).setTranslateX(radius * Math.cos(angle));
            satellites.get(i).setTranslateZ(radius * Math.sin(angle));
        }
    }

    /** Triangles of every mesh and sphere, for the budget of §G. */
    public int triangles() {
        int total = triangles(graticule) + triangles(arcs) + triangles(orbits);
        total += sphereTriangles(CORE_DIVISIONS);
        total += GlobeModel.HOSTS * sphereTriangles(HOST_DIVISIONS);
        total += GlobeModel.SATELLITES * sphereTriangles(SATELLITE_DIVISIONS);
        return total;
    }

    /** Shapes drawn: meshes and spheres. */
    public int shapes() {
        return 1 + 1 + 1 + GlobeModel.orbits() + GlobeModel.HOSTS + GlobeModel.SATELLITES;
    }

    /** What {@link Sphere} makes for a number of divisions: a band of quads plus two caps. */
    static int sphereTriangles(int divisions) {
        int rings = divisions / 2;
        return divisions * (rings - 2) * 2 + 2 * divisions;
    }

    private void fit() {
        double width = stage.getWidth();
        double height = stage.getHeight();
        if (!(width > 0) || !(height > 0)) {
            return;
        }
        double pixelsPerUnit = GlobeView.pixelsPerUnit(width, height);
        double focal = height / 2 / Math.tan(Math.toRadians(OrbitCamera.FIELD_OF_VIEW / 2));
        double distance = focal / pixelsPerUnit;
        camera.setDistanceLimits(1, 1_000_000);
        camera.moveTo(new OrbitCamera.Pose(0, PITCH, distance, 0, 0, 0), 0);
        camera.setShift((width / 2 - GlobeView.centreX(width)) / pixelsPerUnit, 0);
        camera.setClip(Math.max(1, distance - 4 * GlobeModel.RADIUS), distance + 4 * GlobeModel.RADIUS);
    }

    private static TriangleMesh graticule() {
        PrismMesh mesh = new PrismMesh(3, 2);
        double r = GlobeModel.RADIUS;
        int step = (int) GlobeModel.GRATICULE_DEGREES;
        for (int longitude = 0; longitude < 360; longitude += step) {
            int colour = longitude % 90 == 0 ? 0 : 1;
            double lon = Math.toRadians(longitude);
            for (int s = 0; s < GlobeModel.MERIDIAN_PIECES; s++) {
                double[] a = GlobeModel.onSphere(r, Math.toRadians(-90 + 180.0 * s / GlobeModel.MERIDIAN_PIECES), lon);
                double[] b = GlobeModel.onSphere(r, Math.toRadians(-90 + 180.0 * (s + 1) / GlobeModel.MERIDIAN_PIECES), lon);
                mesh.add(a[0], a[1], a[2], b[0], b[1], b[2], WIRE_RADIUS, colour);
            }
        }
        for (int latitude = -90 + step; latitude < 90; latitude += step) {
            int colour = latitude == 0 ? 0 : 1;
            double lat = Math.toRadians(latitude);
            for (int s = 0; s < GlobeModel.PARALLEL_PIECES; s++) {
                double[] a = GlobeModel.onSphere(r, lat, 2 * Math.PI * s / GlobeModel.PARALLEL_PIECES);
                double[] b = GlobeModel.onSphere(r, lat, 2 * Math.PI * (s + 1) / GlobeModel.PARALLEL_PIECES);
                mesh.add(a[0], a[1], a[2], b[0], b[1], b[2], WIRE_RADIUS, colour);
            }
        }
        return mesh.build();
    }

    private static TriangleMesh arcs(GlobeModel model) {
        PrismMesh mesh = new PrismMesh(3, 3);
        List<Color> colours = List.of(ScenePalette.ACCENT_MARK, ScenePalette.HOST_ONLINE, ScenePalette.GATEWAY);
        for (GlobeModel.Arc arc : model.arcs()) {
            double[] p = arc.points();
            int colour = Math.max(0, colours.indexOf(arc.colour()));
            for (int s = 0; s + 5 < p.length; s += 3) {
                mesh.add(p[s], p[s + 1], p[s + 2], p[s + 3], p[s + 4], p[s + 5], ARC_RADIUS, colour);
            }
        }
        return mesh.build();
    }

    private static MeshView unlitMesh(TriangleMesh mesh, javafx.scene.paint.PhongMaterial material) {
        MeshView view = new MeshView(mesh);
        view.setMaterial(material);
        view.setCullFace(CullFace.NONE);
        return view;
    }

    private static int triangles(TriangleMesh mesh) {
        return mesh.getFaces().size() / mesh.getFaceElementSize();
    }
}
