package com.terrascope.fx3d.kit;

import javafx.geometry.Point3D;
import javafx.scene.AmbientLight;
import javafx.scene.DepthTest;
import javafx.scene.DirectionalLight;
import javafx.scene.Group;

/**
 * The root of a 3D scene with its lights and its layers in drawing order. JavaFX neither sorts
 * translucent shapes nor keeps them from writing depth, so the order of the layers is what
 * makes translucency work:
 *
 * <ol>
 *   <li>{@link #ground()}: decals on the ground, painted first and without depth test;</li>
 *   <li>{@link #links()}, {@link #nodes()}, {@link #pulses()}: opaque shapes;</li>
 *   <li>{@link #translucent()}: halos, painted last, never taking the mouse.</li>
 * </ol>
 */
public final class World3D {

    private final Group root = new Group();
    private final AmbientLight ambient = new AmbientLight(ScenePalette.LIGHT_AMBIENT);
    private final DirectionalLight key = new DirectionalLight(ScenePalette.LIGHT_KEY);
    private final DirectionalLight fill = new DirectionalLight(ScenePalette.LIGHT_FILL);
    private final Group ground = new Group();
    private final Group links = new Group();
    private final Group nodes = new Group();
    private final Group pulses = new Group();
    private final Group translucent = new Group();

    public World3D() {
        key.setDirection(new Point3D(0.45, 0.80, 0.40));
        fill.setDirection(new Point3D(-0.6, 0.3, -0.5));
        ground.setDepthTest(DepthTest.DISABLE);
        ground.setMouseTransparent(true);
        links.setMouseTransparent(true);
        pulses.setMouseTransparent(true);
        translucent.setMouseTransparent(true);
        root.getChildren().addAll(ambient, key, fill, ground, links, nodes, pulses, translucent);
    }

    public Group root() {
        return root;
    }

    public Group ground() {
        return ground;
    }

    public Group links() {
        return links;
    }

    public Group nodes() {
        return nodes;
    }

    public Group pulses() {
        return pulses;
    }

    public Group translucent() {
        return translucent;
    }

    public AmbientLight ambientLight() {
        return ambient;
    }

    public DirectionalLight keyLight() {
        return key;
    }

    public DirectionalLight fillLight() {
        return fill;
    }
}
