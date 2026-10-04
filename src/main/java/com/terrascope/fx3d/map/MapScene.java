package com.terrascope.fx3d.map;

import com.terrascope.fx3d.kit.FrameBudget;
import com.terrascope.fx3d.kit.FrameLoop;
import com.terrascope.fx3d.kit.Motion;
import com.terrascope.fx3d.kit.OrbitCamera;
import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.topology.NodeRole;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * What a map shows and how it answers the user: the picture, selection and hover, the labels
 * asked for, the pulses in flight, the beacon and the camera. It draws nothing itself; a
 * {@link MapRenderer} does. Every picture is a function of the calls made and of the time handed
 * to {@link #frame}. Used on one thread, the JavaFX thread in the running app.
 */
public final class MapScene implements MapPointer {

    /**
     * What distinguishes one kind of map from another.
     *
     * @param beacon      true = a ring leaves the gateway every {@link #BEACON_EVERY_SECONDS}
     * @param navigable   true = drag turns the camera and the wheel zooms
     * @param selectable  true = a click selects; false = a click is only reported
     * @param marksActive true = with reduced motion the links that carried pulses are drawn strong
     * @param shedsLoad   true = pulses stop while the JavaFX thread cannot keep up
     * @param pulseCap    the most pulses in flight
     * @param yaw         of the overview, degrees
     * @param pitch       of the overview, degrees
     */
    public record Traits(boolean beacon, boolean navigable, boolean selectable, boolean marksActive,
                         boolean shedsLoad, int pulseCap, double yaw, double pitch) {
    }

    /** The network map. */
    public static final Traits TOPOLOGY = new Traits(true, true, true, true, false, 200, 18, -32);
    /** The live traffic of a capture. */
    public static final Traits TRAFFIC = new Traits(false, false, false, false, true, 80, 18, -32);

    /** A beacon starts this often. */
    public static final double BEACON_EVERY_SECONDS = 6;
    /** A beacon takes this long to reach its full radius. */
    public static final double BEACON_SECONDS = 2.4;
    /** The radius at which a beacon is gone: the first ring. */
    public static final double BEACON_REACH = 120;
    /** With reduced motion the strong links are brought up to date this often. */
    public static final double ACTIVE_LINK_REFRESH_SECONDS = 1;
    /** A camera move takes this long, the large tier of the motion table. */
    public static final double CAMERA_MOVE_SECONDS = 0.32;
    /** The distance from which a focused node is looked at. */
    public static final double FOCUS_DISTANCE = 480;

    private static final double NEAREST = 140;
    private static final double FARTHEST_AT_LEAST = 1200;
    private static final double SMALLEST_EXTENT = 160;
    private static final double FIT_SHARE_OF_EXTENT = 0.80;
    private static final double PIVOT_HEIGHT = 20;
    private static final double SHIFT_PER_DISTANCE = 0.035;
    private static final double ORBIT_DEGREES_PER_PIXEL = 0.30;
    private static final double LOWEST_PITCH = -85;
    private static final double HIGHEST_PITCH = -10;

    private final MapRenderer renderer;
    private final OrbitCamera camera;
    private final Traits traits;
    private final FrameBudget budget = new FrameBudget();

    private MapPicture picture = MapPicture.empty();
    private MapNode gateway;
    private MapRoutes routes = new MapRoutes(picture);
    private MapLabels.Reach reach = MapLabels.Reach.KEY;
    private String selectedId;
    private String hoveredId;
    private Motion motion = Motion.STILL;
    private double time;
    private boolean overview = true;
    private boolean pointerEnabled = true;

    private final List<Pulse> pulses = new ArrayList<>();
    private double[] pulsePositions = new double[0];
    private ProtocolFamily[] pulseFamilies = new ProtocolFamily[0];
    private boolean pulsesShown;
    private boolean beaconShown;

    private final Set<String> pulsedPairs = new HashSet<>();
    private Set<String> strongPairs = Set.of();
    private double nextLinkRefresh;

    private Consumer<String> onSelected = id -> { };
    private Consumer<String> onActivated = id -> { };

    /**
     * @param camera the camera the renderer looks through, made by {@link #newCamera}
     */
    public MapScene(MapRenderer renderer, OrbitCamera camera, Traits traits) {
        this.renderer = Objects.requireNonNull(renderer, "renderer");
        this.camera = Objects.requireNonNull(camera, "camera");
        this.traits = Objects.requireNonNull(traits, "traits");
        renderer.listen(this);
        renderer.setPointerEnabled(true);
        fitOverview();
    }

    /** The camera of a map of this kind, in its overview pose. */
    public static OrbitCamera newCamera(Traits traits) {
        OrbitCamera camera = new OrbitCamera(traits.yaw(), traits.pitch(), FARTHEST_AT_LEAST);
        camera.setPitchLimits(LOWEST_PITCH, HIGHEST_PITCH);
        return camera;
    }

    public OrbitCamera camera() {
        return camera;
    }

    public MapPicture picture() {
        return picture;
    }

    /** The selected node, or null. */
    public String selectedId() {
        return selectedId;
    }

    /** The node under the pointer, or null. */
    public String hoveredId() {
        return hoveredId;
    }

    public int pulsesInFlight() {
        return pulses.size();
    }

    /** True while the camera shows the whole map and follows its size. */
    public boolean overview() {
        return overview;
    }

    /** @param handler receives the node id the user selected, or null when the user cleared the selection */
    public void onSelected(Consumer<String> handler) {
        onSelected = handler == null ? id -> { } : handler;
    }

    /** @param handler receives the node id the user double-clicked */
    public void onActivated(Consumer<String> handler) {
        onActivated = handler == null ? id -> { } : handler;
    }

    /** Replaces the picture. Selection and hover stay when their node is still there. */
    public void show(MapPicture next) {
        picture = Objects.requireNonNull(next, "picture");
        gateway = picture.firstOf(NodeRole.GATEWAY).orElse(null);
        routes = new MapRoutes(picture);
        if (!picture.has(selectedId)) {
            selectedId = null;
        }
        if (!picture.has(hoveredId)) {
            hoveredId = null;
        }
        pulsedPairs.clear();
        strongPairs = Set.of();
        renderer.show(picture);
        renderer.select(picture.node(selectedId).orElse(null));
        renderer.hover(picture.node(hoveredId).orElse(null));
        relabel();
        fitOverview();
        showBeacon();
    }

    public void setReach(MapLabels.Reach next) {
        reach = Objects.requireNonNull(next, "reach");
        relabel();
    }

    /** False = the map lets the mouse through and answers nothing. */
    public void setPointerEnabled(boolean enabled) {
        pointerEnabled = enabled;
        renderer.setPointerEnabled(enabled);
        if (!enabled) {
            hovered(null);
        }
    }

    /** Selects without telling the handler; an id the picture does not have clears the selection. */
    public void select(String nodeId) {
        String next = picture.has(nodeId) ? nodeId : null;
        if (Objects.equals(next, selectedId)) {
            return;
        }
        selectedId = next;
        renderer.select(picture.node(selectedId).orElse(null));
        relabel();
    }

    /** Selects and brings the camera to the node; an id the picture does not have clears the selection. */
    public void focusOn(String nodeId) {
        select(nodeId);
        picture.node(selectedId).ifPresent(node -> {
            overview = false;
            OrbitCamera.Pose now = camera.destination();
            moveCamera(new OrbitCamera.Pose(now.yaw(), now.pitch(),
                    Math.min(now.distance(), FOCUS_DISTANCE), node.x(), -node.height(), node.z()));
        });
    }

    /**
     * Ends a camera move at once, at its destination. For when no frame will come to carry it
     * there: the scene's timer does not run (off screen, or in a snapshot).
     */
    public void finishCameraMove() {
        camera.moveTo(camera.destination(), 0);
        applyCamera();
    }

    /** @param notches positive = closer */
    public void zoom(double notches) {
        overview = false;
        camera.zoom(notches);
        applyCamera();
    }

    public void resetView() {
        overview = true;
        moveCamera(overviewPose());
    }

    /**
     * Sends a pulse along the links from one node to the other. Nothing happens while the scene
     * is paused, when a node is not in the picture, or when {@code pulseCap} pulses are in
     * flight. With reduced motion no pulse flies; the links of the route count as active instead.
     */
    public void pulse(String fromId, String toId, ProtocolFamily family) {
        if (motion == Motion.STILL || family == null) {
            return;
        }
        List<MapNode> route = routes.route(fromId, toId);
        if (route.isEmpty()) {
            return;
        }
        if (motion == Motion.REDUCED) {
            if (traits.marksActive()) {
                for (int i = 1; i < route.size(); i++) {
                    pulsedPairs.add(MapPicture.pairKey(route.get(i - 1).id(), route.get(i).id()));
                }
            }
            return;
        }
        if (pulses.size() < traits.pulseCap() && !(traits.shedsLoad() && budget.exceeded())) {
            pulses.add(new Pulse(route, time, family));
        }
    }

    /** Told whenever play, pause or reduced motion changed. */
    public void setMotion(Motion next) {
        if (next == motion) {
            return;
        }
        motion = Objects.requireNonNull(next, "motion");
        if (motion != Motion.FULL) {
            pulses.clear();
            camera.moveTo(camera.destination(), 0);
            applyCamera();
        }
        pulsedPairs.clear();
        nextLinkRefresh = time + ACTIVE_LINK_REFRESH_SECONDS;
        restyleLinks(Set.of());
        showPulses();
        showBeacon();
    }

    /** The scene is back on screen: what was in flight when it left is history. */
    public void resumed() {
        pulses.clear();
        budget.reset();
        showPulses();
    }

    /**
     * Brings the picture to a moment.
     *
     * @param now     scene time in seconds; never runs backwards
     * @param elapsed seconds since the previous frame
     */
    public void frame(double now, double elapsed) {
        time = Math.max(time, now);
        if (traits.shedsLoad()) {
            if (elapsed <= FrameLoop.LONGEST_FRAME_SECONDS) {
                // A longer step is time moved by a test or a snapshot; no display frame lasts that long.
                budget.frame(elapsed);
            }
            if (budget.exceeded()) {
                pulses.clear();
            }
        }
        if (camera.advance(elapsed)) {
            applyCamera();
        }
        for (int i = pulses.size() - 1; i >= 0; i--) {
            if (pulses.get(i).over(time)) {
                pulses.remove(i);
            }
        }
        showPulses();
        showBeacon();
        if (motion == Motion.REDUCED && traits.marksActive() && time >= nextLinkRefresh) {
            nextLinkRefresh = time + ACTIVE_LINK_REFRESH_SECONDS;
            restyleLinks(Set.copyOf(pulsedPairs));
            pulsedPairs.clear();
        }
    }

    @Override
    public void hovered(String nodeId) {
        String next = pointerEnabled && picture.has(nodeId) ? nodeId : null;
        if (Objects.equals(next, hoveredId)) {
            return;
        }
        hoveredId = next;
        renderer.hover(picture.node(hoveredId).orElse(null));
        relabel();
    }

    @Override
    public void clicked(String nodeId, int clicks) {
        if (!pointerEnabled) {
            return;
        }
        String hit = picture.has(nodeId) ? nodeId : null;
        if (clicks >= 2) {
            if (hit != null) {
                onActivated.accept(hit);
            }
            return;
        }
        if (traits.selectable()) {
            if (hit == null && selectedId == null) {
                return;
            }
            select(hit);
            onSelected.accept(hit);
        } else if (hit != null) {
            onSelected.accept(hit);
        }
    }

    @Override
    public void dragged(double right, double down) {
        if (!pointerEnabled || !traits.navigable()) {
            return;
        }
        overview = false;
        camera.orbit(right * ORBIT_DEGREES_PER_PIXEL, -down * ORBIT_DEGREES_PER_PIXEL);
        applyCamera();
    }

    @Override
    public boolean scrolled(double notches) {
        if (!pointerEnabled || !traits.navigable()) {
            return false;
        }
        zoom(notches);
        return true;
    }

    @Override
    public void resized(double width, double height) {
        fitOverview();
    }

    private void relabel() {
        renderer.label(MapLabels.requests(picture, reach, selectedId, hoveredId));
    }

    private void restyleLinks(Set<String> pairs) {
        if (pairs.equals(strongPairs)) {
            return;
        }
        strongPairs = pairs;
        picture = picture.withStrongLinks(pairs);
        renderer.show(picture);
    }

    private void showPulses() {
        int count = pulses.size();
        if (count == 0 && !pulsesShown) {
            return;
        }
        if (pulsePositions.length < count * 3) {
            pulsePositions = new double[Math.max(count * 3, 48)];
            pulseFamilies = new ProtocolFamily[pulsePositions.length / 3];
        }
        for (int i = 0; i < count; i++) {
            Pulse pulse = pulses.get(i);
            pulse.locate(time, pulsePositions, 3 * i);
            pulseFamilies[i] = pulse.family();
        }
        renderer.pulses(pulsePositions, pulseFamilies, count);
        pulsesShown = count > 0;
    }

    private void showBeacon() {
        MapNode beaconGateway = traits.beacon() && motion == Motion.FULL
                ? gateway
                : null;
        double phase = time % BEACON_EVERY_SECONDS;
        if (beaconGateway == null || phase >= BEACON_SECONDS) {
            if (beaconShown) {
                renderer.beacon(0, 0, 0, 0);
                beaconShown = false;
            }
            return;
        }
        double grown = phase / BEACON_SECONDS;
        double radius = beaconGateway.radius() + (BEACON_REACH - beaconGateway.radius()) * grown;
        renderer.beacon(beaconGateway.x(), beaconGateway.z(), radius, 1 - grown);
        beaconShown = true;
    }

    private void fitOverview() {
        double extent = Math.max(picture.extent(), SMALLEST_EXTENT);
        camera.setDistanceLimits(NEAREST, Math.max(FARTHEST_AT_LEAST, extent * 6));
        if (overview) {
            camera.moveTo(overviewPose(), 0);
        }
        applyCamera();
    }

    private OrbitCamera.Pose overviewPose() {
        double distance = overviewDistance(picture.extent(), renderer.width(), renderer.height());
        return new OrbitCamera.Pose(traits.yaw(), traits.pitch(), distance, 0, -PIVOT_HEIGHT, 0);
    }

    /** The distance from which a map of this extent fills a view of this size. */
    public static double overviewDistance(double extent, double width, double height) {
        return OrbitCamera.distanceToFit(Math.max(extent, SMALLEST_EXTENT) * FIT_SHARE_OF_EXTENT, width, height);
    }

    /** The radius a view shows around the centre of a map of this extent. */
    public static double shownExtent(double extent) {
        return Math.max(extent, SMALLEST_EXTENT);
    }

    private void moveCamera(OrbitCamera.Pose pose) {
        camera.moveTo(pose, motion == Motion.FULL ? CAMERA_MOVE_SECONDS : 0);
        applyCamera();
    }

    private void applyCamera() {
        double distance = camera.distance();
        double extent = Math.max(picture.extent(), SMALLEST_EXTENT);
        camera.setShift(0, distance * SHIFT_PER_DISTANCE);
        camera.setClip(Math.max(1, distance * 0.02), distance * 4 + extent * 4);
        renderer.cameraMoved();
    }
}
