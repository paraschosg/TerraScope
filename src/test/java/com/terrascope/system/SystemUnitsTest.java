package com.terrascope.system;

import com.terrascope.model.system.DiskUsage;
import com.terrascope.model.system.SystemLoad;
import com.terrascope.model.system.SystemUnits;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SystemUnitsTest {

    @Test
    void sizesReadLikeExplorer() {
        assertEquals("900 B", SystemUnits.bytes(900));
        assertEquals("16 GB", SystemUnits.bytes(17_179_869_184L));
        assertEquals("15.7 GB", SystemUnits.bytes(16_861_405_184L));
        assertEquals("476 GB", SystemUnits.bytes(511_101_108_224L));
        assertEquals("1.82 TB", SystemUnits.bytes(2_000_398_934_016L));
        assertEquals("1 MB", SystemUnits.bytes(1_048_000), "999.5 KB and more read as the next unit");
        assertEquals("5 MB", SystemUnits.bytes(5_120L * 1024));
    }

    @Test
    void speedsAndDurations() {
        assertEquals("800 MHz", SystemUnits.megahertz(800));
        assertEquals("2.42 GHz", SystemUnits.megahertz(2419));
        assertEquals("3 GHz", SystemUnits.megahertz(3000));
        assertEquals("1 Gbit/s", SystemUnits.bitRate(1_000_000_000L));
        assertEquals("2.5 Gbit/s", SystemUnits.bitRate(2_500_000_000L));
        assertEquals("867 Mbit/s", SystemUnits.bitRate(866_700_000L));
        assertEquals("less than a minute", SystemUnits.duration(Duration.ofSeconds(40)));
        assertEquals("1 minute", SystemUnits.duration(Duration.ofSeconds(90)));
        assertEquals("5 hours 12 minutes", SystemUnits.duration(Duration.ofMinutes(312)));
        assertEquals("7 days 5 hours", SystemUnits.duration(Duration.ofHours(173).plusMinutes(25)));
        assertEquals("2 days", SystemUnits.duration(Duration.ofDays(2)));
    }

    @Test
    void recordsKeepTheirValuesSane() {
        DiskUsage disk = new DiskUsage("C:", null, null, 100, 150);
        assertEquals(100, disk.freeBytes(), "free never exceeds the size");
        assertEquals(0, disk.usedFraction());
        assertEquals("C:", disk.displayName());
        assertEquals("C: Windows", new DiskUsage("C:", "Windows", "", 1, 0).displayName());
        SystemLoad unknown = new SystemLoad(Instant.EPOCH, Double.NaN, 5, 0);
        assertFalse(unknown.cpuKnown());
        assertEquals(0, unknown.memoryFraction());
        SystemLoad busy = new SystemLoad(Instant.EPOCH, 1.4, 3, 4);
        assertTrue(busy.cpuKnown());
        assertEquals(1, busy.cpu());
        assertEquals(0.75, busy.memoryFraction());
    }
}
