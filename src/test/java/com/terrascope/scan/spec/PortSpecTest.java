package com.terrascope.scan.spec;

import com.terrascope.scan.data.BuiltinServices;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PortSpecTest {

    /** Deterministic stand-in for a frequency table: 80, 443, 22, then 1000, 1001, ... */
    private static final TopPorts FAKE_TOP = new TopPorts() {
        @Override
        public int[] topTcp(int n) {
            int[] out = new int[Math.min(n, 2000)];
            int[] head = {80, 443, 22};
            for (int i = 0; i < out.length; i++) out[i] = i < head.length ? head[i] : 1000 + i;
            return out;
        }

        @Override
        public String source() {
            return "fake";
        }
    };

    @Test
    void list() {
        assertArrayEquals(new int[] {22, 80, 443}, PortSpec.parse("22,80,443", null).ports());
        assertArrayEquals(new int[] {22, 80, 443}, PortSpec.parse(" 443 , 22,80 ", null).ports());
    }

    @Test
    void duplicatesAndOverlapsCollapse() {
        PortSpec p = PortSpec.parse("80,80,79-81,81", null);
        assertArrayEquals(new int[] {79, 80, 81}, p.ports());
        assertEquals("79-81", p.canonical());
    }

    @Test
    void range() {
        PortSpec p = PortSpec.parse("1-1024", null);
        assertEquals(1024, p.size());
        assertTrue(p.contains(1));
        assertTrue(p.contains(1024));
        assertFalse(p.contains(1025));
    }

    @Test
    void openEndedRanges() {
        assertEquals(1024, PortSpec.parse("-1024", null).size());
        assertEquals(65_535 - 60_000 + 1, PortSpec.parse("60000-", null).size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"all", "ALL", "-", "*", "1-65535", "-65535", "1-"})
    void everything(String spec) {
        PortSpec p = PortSpec.parse(spec, null);
        assertEquals(65_535, p.size());
        assertEquals("1-65535", p.canonical());
    }

    @Test
    void topN() {
        assertArrayEquals(new int[] {22, 80, 443}, PortSpec.parse("top3", FAKE_TOP).ports());
        assertEquals(100, PortSpec.parse("top100", FAKE_TOP).size());
        assertEquals(1000, PortSpec.parse("top1000", FAKE_TOP).size());
        assertEquals(100, PortSpec.parse("TOP-100", FAKE_TOP).size());
        assertEquals(100, PortSpec.parse("top 100", FAKE_TOP).size());
    }

    @Test
    void topNCombinesWithExplicitPorts() {
        PortSpec p = PortSpec.parse("top3,8000-8002,22", FAKE_TOP);
        assertArrayEquals(new int[] {22, 80, 443, 8000, 8001, 8002}, p.ports());
        assertEquals("22,80,443,8000-8002", p.canonical());
    }

    @Test
    void topNWithTheBuiltinFallback() {
        BuiltinServices b = new BuiltinServices();
        int[] top100 = PortSpec.parse("top100", b).ports();
        assertEquals(100, top100.length);
        assertTrue(Arrays.binarySearch(top100, 80) >= 0);
        assertTrue(Arrays.binarySearch(top100, 443) >= 0);
        assertTrue(Arrays.binarySearch(top100, 445) >= 0);
        assertEquals(1000, PortSpec.parse("top1000", b).size());
    }

    @Test
    void topNWithoutATableIsAnError() {
        assertTrue(assertThrows(SpecException.class, () -> PortSpec.parse("top100", null)).getMessage().contains("frequency"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "0", "65536", "70000", "99999999999", "-0", "0-10", "10-65536",
            "80-22", "1-2-3", "--", "a", "http", "80;443", "80 443", "22,,80", ",22", "22,", "",  "  ",
            "top", "top0", "top65536", "topx", "top-", "1.5", "+80", "0x50", "80/tcp",
            "T:80", "U:53", "S:9", "22,U:53", "80 -oN x", "$(id)"})
    void invalidInput(String spec) {
        SpecException e = assertThrows(SpecException.class, () -> PortSpec.parse(spec, FAKE_TOP), "'" + spec + "'");
        assertFalse(e.getMessage().isBlank());
    }

    @Test
    void nullInput() {
        assertThrows(SpecException.class, () -> PortSpec.parse(null, null));
    }

    @Test
    void errorNamesTheOffendingToken() {
        SpecException e = assertThrows(SpecException.class, () -> PortSpec.parse("22,80,70000,443", null));
        assertEquals("70000", e.token());
        assertEquals(6, e.position());
        assertTrue(e.getMessage().contains("70000"));
        SpecException spaced = assertThrows(SpecException.class, () -> PortSpec.parse("22,  0-10", null));
        assertEquals("0-10", spaced.token());
        assertEquals(5, spaced.position(), "the position of the item, not of the blanks before it");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "1,2,3,5,7,8,9,100 | 1-3,5,7-9,100",
            "443,80,22         | 22,80,443",
            "65535,65534       | 65534-65535",
            "5                 | 5"})
    void canonicalForm(String spec, String canonical) {
        PortSpec p = PortSpec.parse(spec, null);
        assertEquals(canonical, p.canonical());
        assertArrayEquals(p.ports(), PortSpec.parse(p.canonical(), null).ports(), "canonical form must parse back to the same set");
    }

    @Test
    void canonicalFormOnlyContainsCharactersThatAreSafeOnACommandLine() {
        assertTrue(PortSpec.parse("top1000,1-100,65000-", FAKE_TOP).canonical().matches("[0-9,\\-]+"));
    }

    @Test
    void returnedArrayIsACopy() {
        PortSpec p = PortSpec.parse("22,80", null);
        p.ports()[0] = 9999;
        assertArrayEquals(new int[] {22, 80}, p.ports());
    }

    @Test
    void aVeryLongButLegitimateListIsAccepted() {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 2000; i += 2) sb.append(i).append(',');
        sb.setLength(sb.length() - 1);
        assertEquals(1000, PortSpec.parse(sb.toString(), null).size());
    }
}
