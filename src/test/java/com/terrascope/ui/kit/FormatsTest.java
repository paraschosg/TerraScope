package com.terrascope.ui.kit;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FormatsTest {

    private static final ZoneId UTC = ZoneOffset.UTC;
    private static final Instant NOW = Instant.parse("2026-09-30T08:41:00Z");

    /** Tests write "_" for the narrow no-break space. */
    private static String n(String expected) {
        return expected.replace('_', ' ');
    }

    @ParameterizedTest
    @CsvSource({"0,0", "7,7", "999,999", "1000,1_000", "12482,12_482", "1840000,1_840_000", "-12482,-12_482"})
    void count(long value, String expected) {
        assertEquals(n(expected), Formats.count(value));
    }

    @ParameterizedTest
    @CsvSource({"9999,9_999", "12482,12.5_k", "184000,184_k", "999999,1_M", "1840000,1.84_M", "1000000,1_M",
            "12400000,12.4_M", "2500000000,2.5_G"})
    void compact(long value, String expected) {
        assertEquals(n(expected), Formats.compact(value));
    }

    @ParameterizedTest
    @CsvSource({"0,0_B", "512,512_B", "1500,1.5_kB", "12500000,12.5_MB", "1840000000,1.84_GB", "999999,1_MB"})
    void bytes(long value, String expected) {
        assertEquals(n(expected), Formats.bytes(value));
    }

    @ParameterizedTest
    @CsvSource({"850,850_bit/s", "12400,12.4_kbit/s", "2400000,2.4_Mbit/s"})
    void bitRate(double value, String expected) {
        assertEquals(n(expected), Formats.bitRate(value));
    }

    @ParameterizedTest
    @CsvSource({"0,0_s", "850,850_ms", "12000,12_s", "120000,2_min", "252000,4_min 12_s", "3900000,1_h 5_min",
            "273600000,3_d 4_h"})
    void duration(long millis, String expected) {
        assertEquals(n(expected), Formats.duration(Duration.ofMillis(millis)));
    }

    @Test
    void estimateClockSecondsAndPercent() {
        assertEquals("less than a minute", Formats.estimate(Duration.ofSeconds(40)));
        assertEquals(n("about 2_min"), Formats.estimate(Duration.ofSeconds(110)));
        assertEquals("0:07", Formats.clock(Duration.ofSeconds(7)));
        assertEquals("12:04", Formats.clock(Duration.ofSeconds(724)));
        assertEquals("1:02:03", Formats.clock(Duration.ofSeconds(3723)));
        assertEquals("1.204118", Formats.seconds(1_204_118_000L));
        assertEquals(n("46_%"), Formats.percent(0.4612));
        assertEquals(n("<1_%"), Formats.percent(0.001));
        assertEquals(n("0_%"), Formats.percent(0));
    }

    @Test
    void seenAgoAndDates() {
        assertEquals("now", Formats.seen(NOW.minusSeconds(20), NOW, UTC));
        assertEquals("08:14", Formats.seen(NOW.minus(Duration.ofMinutes(27)), NOW, UTC));
        assertEquals("22 Sep", Formats.seen(Instant.parse("2026-09-22T10:00:00Z"), NOW, UTC));
        assertEquals("22 Sep 2025", Formats.seen(Instant.parse("2025-09-22T10:00:00Z"), NOW, UTC));
        assertEquals("just now", Formats.ago(NOW.minusSeconds(5), NOW, UTC));
        assertEquals(n("3_min ago"), Formats.ago(NOW.minus(Duration.ofMinutes(3)), NOW, UTC));
        assertEquals(n("2_h ago"), Formats.ago(NOW.minus(Duration.ofHours(2)), NOW, UTC));
        assertEquals("yesterday, 18:20", Formats.ago(Instant.parse("2026-09-29T18:20:00Z"), NOW, UTC));
        assertEquals("25 Sep", Formats.ago(Instant.parse("2026-09-25T18:20:00Z"), NOW, UTC));
        assertEquals("30 Sep 2026, 08:41", Formats.dateTime(NOW, UTC));
        assertEquals("08:41:00", Formats.timeSeconds(NOW, UTC));
    }

    @Test
    void addressesAndCounts() {
        assertEquals("…1.42", Formats.addressTail("192.168.1.42"));
        assertEquals("fe80::1", Formats.addressTail("fe80::1"));
        assertEquals("192.168.1.42:443", Formats.endpoint("192.168.1.42", 443));
        assertEquals("[fe80::1]:443", Formats.endpoint("fe80::1", 443));
        assertEquals("A4:5E:60:C1:02:9F", Formats.mac("a4-5e-60-c1-02-9f"));
        assertEquals("not a mac", Formats.mac("not a mac"));
        assertEquals("1 device", Formats.plural(1, "device", "devices"));
        assertEquals(n("12_482 devices"), Formats.plural(12_482, "device", "devices"));
        assertEquals("142 of 254 addresses", Formats.ofTotal(142, 254, "addresses"));
    }
}
