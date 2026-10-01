package com.terrascope.fx3d.kit;

import javafx.scene.paint.Color;
import javafx.scene.shape.TriangleMesh;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.LongConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The pieces of the kit that need no JavaFX thread. */
class KitTest {

    @Test
    void linkPrismsRunFromEndToEndAtTheirRadiusWithNormalsOutwards() {
        Random random = new Random(3);
        for (int trial = 0; trial < 2000; trial++) {
            double[] a = {random.nextGaussian() * 300, random.nextGaussian() * 300, random.nextGaussian() * 300};
            double[] b = trial % 100 == 0
                    ? new double[] {a[0], a[1] + 50 * (trial % 200 == 0 ? 1 : -1), a[2]}
                    : new double[] {random.nextGaussian() * 300, random.nextGaussian() * 300, random.nextGaussian() * 300};
            double radius = 0.5 + random.nextDouble();
            TriangleMesh mesh = new PrismMesh(3, 1).add(a[0], a[1], a[2], b[0], b[1], b[2], radius, 0).build();
            float[] points = mesh.getPoints().toArray(null);
            double[] axis = unit(b[0] - a[0], b[1] - a[1], b[2] - a[2]);
            for (int p = 0; p < points.length / 3; p++) {
                double[] end = p % 2 == 0 ? a : b;
                double dx = points[3 * p] - end[0];
                double dy = points[3 * p + 1] - end[1];
                double dz = points[3 * p + 2] - end[2];
                assertEquals(radius, Math.sqrt(dx * dx + dy * dy + dz * dz), 1e-3, "rim point at the radius");
                assertEquals(0, dx * axis[0] + dy * axis[1] + dz * axis[2], 1e-3, "rim point square to the axis");
            }
            int[] faces = mesh.getFaces().toArray(null);
            double[] middle = {(a[0] + b[0]) / 2, (a[1] + b[1]) / 2, (a[2] + b[2]) / 2};
            for (int f = 0; f < faces.length; f += 6) {
                double[] p0 = point(points, faces[f]);
                double[] p1 = point(points, faces[f + 2]);
                double[] p2 = point(points, faces[f + 4]);
                double[] normal = cross(minus(p1, p0), minus(p2, p0));
                double[] centre = {(p0[0] + p1[0] + p2[0]) / 3, (p0[1] + p1[1] + p2[1]) / 3, (p0[2] + p1[2] + p2[2]) / 3};
                double[] out = minus(centre, middle);
                double along = out[0] * axis[0] + out[1] * axis[1] + out[2] * axis[2];
                double[] radial = {out[0] - along * axis[0], out[1] - along * axis[1], out[2] - along * axis[2]};
                assertTrue(dot(normal, radial) > 0, "face " + f / 6 + " faces away from the axis");
            }
        }
    }

    @Test
    void aSegmentOfNoLengthIsLeftOut() {
        PrismMesh mesh = new PrismMesh(3, 1).add(1, 2, 3, 1, 2, 3, 1, 0).add(0, 0, 0, Double.NaN, 0, 0, 1, 0);
        assertEquals(0, mesh.segments());
    }

    @Test
    void labelsRespectTheCapTheBudgetAndNeverOverlap() {
        TextMeasure measure = new TextMeasure() {
            @Override
            public double width(String text) {
                return 6.05 * text.length();
            }

            @Override
            public double lineHeight() {
                return 13;
            }

            @Override
            public double ascent() {
                return 10;
            }
        };
        FlatProjection projection = new FlatProjection();
        projection.update(0, 0, 0, 1, 640, 400);
        Random random = new Random(1);
        List<LabelRequest> requests = new ArrayList<>();
        for (int i = 0; i < 600; i++) {
            requests.add(new LabelRequest("n" + i, "192.168.1." + i, LabelStyle.PLAIN,
                    i == 0 ? LabelRequest.GATEWAY : LabelRequest.HOST, false,
                    random.nextDouble() * 1400 - 700, 0, random.nextDouble() * 900 - 450, 5));
        }
        requests.add(new LabelRequest("long", "x".repeat(200), LabelStyle.ACCENT, LabelRequest.SELECTED, true, 0, 0, 0, 5));
        List<PlacedLabel> placed = new LabelPlanner(measure).plan(requests, projection, 1280, 800, 999);
        assertEquals(LabelPlanner.CAP, placed.size());
        assertEquals("long", placed.getFirst().key(), "the selection comes first");
        assertEquals(36, placed.getFirst().text().codePointCount(0, placed.getFirst().text().length()));
        assertEquals("n0", placed.get(1).key());
        for (int i = 0; i < placed.size(); i++) {
            PlacedLabel one = placed.get(i);
            assertEquals(Math.rint(one.x()), one.x());
            assertTrue(one.x() >= 0 && one.y() >= 0 && one.x() + one.width() <= 1280 && one.y() + one.height() <= 800);
            for (int j = i + 1; j < placed.size(); j++) {
                PlacedLabel other = placed.get(j);
                boolean apart = one.x() + one.width() <= other.x() || other.x() + other.width() <= one.x()
                        || one.y() + one.height() <= other.y() || other.y() + other.height() <= one.y();
                assertTrue(apart, one.key() + " overlaps " + other.key());
            }
        }
        assertEquals(3, LabelPlanner.budgetFor(120, 80));
        assertTrue(LabelPlanner.budgetFor(336, 220) < 10);
        assertEquals(0, LabelPlanner.budgetFor(0, 0));
        assertEquals(LabelPlanner.CAP, LabelPlanner.budgetFor(4000, 3000));
    }

    @Test
    void theLoopRunsOnlyWhilePlayingAndOnScreenAndNeverAfterClose() {
        List<String> calls = new ArrayList<>();
        LongConsumer[] frame = new LongConsumer[1];
        FrameSource.Factory factory = onFrame -> {
            frame[0] = onFrame;
            calls.add("made");
            return new FrameSource() {
                @Override
                public void start() {
                    calls.add("start");
                }

                @Override
                public void stop() {
                    calls.add("stop");
                }
            };
        };
        List<Double> elapsed = new ArrayList<>();
        FrameLoop loop = new FrameLoop(factory, elapsed::add);
        loop.play();
        assertFalse(loop.running(), "not on screen yet");
        assertTrue(calls.isEmpty(), "no timer before it is needed");
        loop.setOnScreen(true);
        assertTrue(loop.running());
        frame[0].accept(1_000_000_000L);
        frame[0].accept(1_016_000_000L);
        frame[0].accept(5_000_000_000L);
        assertEquals(List.of(0.0, 0.016, FrameLoop.LONGEST_FRAME_SECONDS), elapsed.stream()
                .map(value -> Math.round(value * 1000) / 1000.0).toList());
        loop.setOnScreen(false);
        assertFalse(loop.running());
        loop.setOnScreen(true);
        frame[0].accept(9_000_000_000L);
        assertEquals(0.0, elapsed.getLast(), "no catch-up after coming back");
        loop.pause();
        assertFalse(loop.running());
        loop.play();
        loop.close();
        assertFalse(loop.running());
        loop.play();
        loop.setOnScreen(true);
        assertFalse(loop.running());
        frame[0].accept(10_000_000_000L);
        assertEquals(List.of("made", "start", "stop", "start", "stop", "start", "stop"), calls);
    }

    @Test
    void theTwoDimensionalViewIsChosenWithout3dWhenForcedAndForContrastThemes() {
        assertEquals(RenderMode.SPATIAL, RenderMode.choose(false, true, false));
        assertEquals(RenderMode.FLAT, RenderMode.choose(false, false, false));
        assertEquals(RenderMode.FLAT, RenderMode.choose(true, true, false));
        assertEquals(RenderMode.FLAT_HIGH_CONTRAST, RenderMode.choose(false, true, true));
        assertEquals("terrascope.fx3d.force2d", RenderMode.FORCE_FLAT_PROPERTY);
    }

    @Test
    void coloursHaveTheContrastOfTheDesign() {
        Color backdrop = ScenePalette.BACKDROP;
        assertContrast(8.47, ScenePalette.GATEWAY, backdrop);
        assertContrast(7.40, ScenePalette.THIS_COMPUTER, backdrop);
        assertContrast(3.80, ScenePalette.HOST_ONLINE, backdrop);
        assertContrast(5.73, ScenePalette.HOST_NEW, backdrop);
        assertContrast(5.54, ScenePalette.HOST_OFFLINE, backdrop);
        assertContrast(4.34, ScenePalette.ACCENT_MARK, backdrop);
        assertContrast(3.46, ScenePalette.LINK, backdrop);
        assertContrast(7.92, ScenePalette.LINK_ACTIVE, backdrop);
        assertContrast(8.84, ScenePalette.LABEL_TEXT_ON_FILL, ScenePalette.LABEL_FILL_GATEWAY);
        assertContrast(5.98, ScenePalette.LABEL_TEXT_ON_FILL, ScenePalette.LABEL_FILL_ACCENT);
        assertTrue(contrast(ScenePalette.LABEL_TEXT, ScenePalette.LABEL_FILL) > 16);
        for (var family : com.terrascope.model.capture.ProtocolFamily.values()) {
            assertTrue(contrast(ScenePalette.of(family), backdrop) >= 3.27 - 0.01, family + " pulse");
        }
    }

    @Test
    void fadesHaveTwelveStepsAndClampTheirStrength() {
        assertEquals(12, Materials.FADE_STEPS);
        assertEquals(0, Materials.Fade.stepOf(-1));
        assertEquals(0, Materials.Fade.stepOf(Double.NaN));
        assertEquals(12, Materials.Fade.stepOf(7));
        assertEquals(6, Materials.Fade.stepOf(0.5));
    }

    @Test
    void addressesAreReadWithoutAskingTheNetwork() {
        assertEquals(AddressLiteral.Scope.LOOPBACK, AddressLiteral.scope("127.0.0.1"));
        assertEquals(AddressLiteral.Scope.LOOPBACK, AddressLiteral.scope("::1"));
        assertEquals(AddressLiteral.Scope.LOCAL_NETWORK, AddressLiteral.scope("192.168.1.1"));
        assertEquals(AddressLiteral.Scope.LOCAL_NETWORK, AddressLiteral.scope("fe80::1%eth0"));
        assertEquals(AddressLiteral.Scope.LOCAL_NETWORK, AddressLiteral.scope("fd00::5"));
        assertEquals(AddressLiteral.Scope.LOCAL_NETWORK, AddressLiteral.scope("255.255.255.255"));
        assertEquals(AddressLiteral.Scope.LOCAL_NETWORK, AddressLiteral.scope("ff02::fb"));
        assertEquals(AddressLiteral.Scope.PUBLIC, AddressLiteral.scope("8.8.8.8"));
        assertEquals(AddressLiteral.Scope.PUBLIC, AddressLiteral.scope("example.invalid"));
        assertEquals(AddressLiteral.Scope.PUBLIC, AddressLiteral.scope((String) null));
        assertEquals(42, AddressLiteral.lowByte("10.0.0.42"));
        int named = AddressLiteral.lowByte("printer.lan");
        assertEquals(named, AddressLiteral.lowByte("printer.lan"));
        assertTrue(named >= 0 && named < 256);
        double fraction = AddressLiteral.stableFraction("x");
        assertTrue(fraction >= 0 && fraction < 1);
    }

    private static void assertContrast(double expected, Color one, Color other) {
        assertEquals(expected, contrast(one, other), 0.015, one + " on " + other);
    }

    static double contrast(Color one, Color other) {
        double a = luminance(one);
        double b = luminance(other);
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    }

    private static double luminance(Color colour) {
        return 0.2126 * linear(colour.getRed()) + 0.7152 * linear(colour.getGreen()) + 0.0722 * linear(colour.getBlue());
    }

    private static double linear(double channel) {
        return channel <= 0.04045 ? channel / 12.92 : Math.pow((channel + 0.055) / 1.055, 2.4);
    }

    private static double[] unit(double x, double y, double z) {
        double length = Math.sqrt(x * x + y * y + z * z);
        return new double[] {x / length, y / length, z / length};
    }

    private static double[] point(float[] points, int index) {
        return new double[] {points[3 * index], points[3 * index + 1], points[3 * index + 2]};
    }

    private static double[] minus(double[] a, double[] b) {
        return new double[] {a[0] - b[0], a[1] - b[1], a[2] - b[2]};
    }

    private static double[] cross(double[] a, double[] b) {
        return new double[] {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }
}
