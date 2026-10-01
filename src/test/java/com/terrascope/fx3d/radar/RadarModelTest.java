package com.terrascope.fx3d.radar;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RadarModelTest {

    @Test
    void bearingAndRingFollowFromTheLastByte() {
        RadarModel model = new RadarModel();
        RadarModel.Blip blip = model.hostFound("192.168.1.64", null, 0, false, 0, false);
        assertEquals(Math.PI / 2, blip.bearing(), 1e-12, "64 of 256 is a quarter turn");
        assertEquals((1 + 64 % 4 - 0.5) * 100, blip.distance(), 1e-12);
        RadarModel.Blip seven = model.hostFound("10.0.0.7", null, 0, false, 0, false);
        assertEquals((1 + 7 % 4 - 0.5) * 100, seven.distance(), 1e-12);
        assertEquals(blip.x(), new RadarModel().hostFound("192.168.1.64", "x", 3, true, 9, true).x(), 1e-12,
                "the same address always lands in the same place");
    }

    @Test
    void radiusGrowsWithOpenPortsUpToTwelve() {
        RadarModel model = new RadarModel();
        assertEquals(6, model.hostFound("10.0.0.1", null, 0, false, 0, false).radius());
        assertEquals(8.5, model.hostFound("10.0.0.2", null, 5, false, 0, false).radius());
        assertEquals(12, model.hostFound("10.0.0.3", null, 400, false, 0, false).radius());
        assertEquals(6, model.hostFound("10.0.0.4", null, -3, false, 0, false).radius());
    }

    @Test
    void repeatedCallsUpdateTheMarkAndSharedLastBytesCluster() {
        RadarModel model = new RadarModel();
        RadarModel.Blip first = model.hostFound("192.168.1.9", "nas", 1, false, 0, false);
        assertSame(first, model.hostFound("192.168.1.9", "nas", 4, true, 1, false));
        assertEquals(4, first.openPorts());
        assertTrue(first.fresh());
        assertSame(first, model.hostFound("192.168.2.9", null, 0, false, 2, false));
        assertTrue(first.cluster());
        assertEquals(1, model.blips().size());
        assertEquals(2, model.hostCount());
        assertEquals("nas · 192.168.1.9 +1 NEW", first.text());
    }

    @Test
    void ipv6AndHostNamesArePlacedWithoutFailing() {
        RadarModel model = new RadarModel();
        assertNotNull(model.hostFound("fe80::1:ff", null, 0, false, 0, false));
        assertEquals(0xff, model.blips().getFirst().slot());
        assertNotNull(model.hostFound("printer.lan", null, 0, false, 0, false));
        assertNotNull(model.hostFound("[2001:db8::10]", null, 0, false, 0, false));
        assertNull(model.hostFound(null, null, 0, false, 0, false));
        assertNull(model.hostFound("   ", null, 0, false, 0, false));
    }

    @Test
    void neverMoreThanTheCapOfBlips() {
        RadarModel model = new RadarModel();
        for (int third = 0; third < 4; third++) {
            for (int last = 0; last < 256; last++) {
                model.hostFound("10.0." + third + "." + last, null, 0, false, 0, false);
            }
        }
        assertEquals(RadarModel.BLIP_CAP, model.blips().size());
        assertEquals(1024, model.hostCount());
    }

    @Test
    void blipsGrowAndFreshOnesRippleOnlyWhenAnimated() {
        RadarModel model = new RadarModel();
        RadarModel.Blip grown = model.hostFound("10.0.0.1", null, 0, true, 5, false);
        assertEquals(1, grown.growth(5));
        RadarModel.Blip growing = model.hostFound("10.0.0.2", null, 0, true, 5, true);
        assertEquals(0, growing.growth(5));
        assertEquals(1, growing.growth(5 + RadarModel.GROW_SECONDS));
        RadarModel.Blip[] out = new RadarModel.Blip[RadarModel.RIPPLES];
        assertEquals(1, model.ripples(5.5, out));
        assertSame(growing, out[0]);
        assertEquals(0, model.ripples(5 + RadarModel.RIPPLE_SECONDS, out));
        for (int i = 0; i < 10; i++) {
            model.hostFound("10.0.1." + (10 + i), null, 0, true, 6, true);
        }
        assertEquals(RadarModel.RIPPLES, model.ripples(6.1, out), "six pooled ripples");
    }

    @Test
    void progressIsClampedAndSelectionFollowsAddresses() {
        RadarModel model = new RadarModel();
        model.setProgress(1.7);
        assertEquals(1, model.progress());
        model.setProgress(Double.NaN);
        assertEquals(0, model.progress());
        model.hostFound("10.0.0.5", null, 0, false, 0, false);
        model.select("10.0.0.5");
        assertNotNull(model.selected());
        model.select("10.9.9.9");
        assertNull(model.selected());
        model.select("10.0.0.5");
        model.reset();
        assertNull(model.selected());
        assertTrue(model.blips().isEmpty());
    }
}
