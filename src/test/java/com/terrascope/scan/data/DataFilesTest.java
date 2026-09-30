package com.terrascope.scan.data;

import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.scan.nmap.NmapInstallation;
import com.terrascope.scan.nmap.NmapLocator;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DataFilesTest {

    /** Written for this test in the documented format; the numbers are made up. */
    private static final String SERVICES = """
            # comment line
            #
            alpha\t10/tcp\t0.100000\t# first service
            alpha\t10/udp\t0.500000
            beta\t20/tcp\t0.300000
            gamma\t30/tcp\t0.300000\t# same frequency as beta
            unknown\t40/tcp\t0.050000
            delta\t50/sctp\t0.000000
            spaces   60/tcp   0.200000   # separated by blanks
            broken-line
            bad\tnotaport/tcp\t0.1
            bad\t70/icmp\t0.1
            bad\t80/tcp\tnot-a-number
            bad\t99999/tcp\t0.1
            """;

    private static final String MAC_PREFIXES = """
            # comment
            AABBCC Twenty Four Bit Vendor
            AABBCCD Twenty Eight Bit Vendor
            AABBCCDEF Thirty Six Bit Vendor
            112233 Vendor, with punctuation (and more)
            11223 too short
            GGHHII not hex
            445566
            """;

    @Test
    void servicesFormat() throws IOException {
        NmapServicesDb db = NmapServicesDb.parse(new StringReader(SERVICES), "test");
        assertEquals(5, db.size(TransportProtocol.TCP));
        assertEquals(1, db.size(TransportProtocol.UDP));
        assertEquals(1, db.size(TransportProtocol.SCTP));
        assertEquals(5, db.skippedLines());
        assertEquals("alpha", db.nameOf(10, TransportProtocol.TCP));
        assertEquals("first service", db.lookup(10, TransportProtocol.TCP).comment());
        assertEquals(0.5, db.lookup(10, TransportProtocol.UDP).frequency());
        assertNull(db.nameOf(40, TransportProtocol.TCP), "'unknown' is not a name");
        assertNull(db.nameOf(11, TransportProtocol.TCP));
        assertEquals("separated by blanks", db.lookup(60, TransportProtocol.TCP).comment());
        assertTrue(db.source().contains("test"));
    }

    @Test
    void topPortsAreOrderedByFrequencyThenFileOrder() throws IOException {
        NmapServicesDb db = NmapServicesDb.parse(new StringReader(SERVICES), "test");
        assertArrayEquals(new int[] {20, 30, 60, 10, 40}, db.topTcp(100));
        assertArrayEquals(new int[] {20, 30}, db.topTcp(2));
        assertArrayEquals(new int[] {10},
                db.top(5, TransportProtocol.UDP).stream().mapToInt(NmapServicesDb.Service::port).toArray());
    }

    @Test
    void macPrefixFormatAndLongestPrefixMatch() throws IOException {
        MacVendorDb db = MacVendorDb.parse(new StringReader(MAC_PREFIXES));
        assertEquals(4, db.size());
        assertEquals(2, db.size(6));
        assertEquals(1, db.size(7));
        assertEquals(1, db.size(9));
        assertEquals(3, db.skippedLines());
        assertEquals("Thirty Six Bit Vendor", db.lookup("AA:BB:CC:DE:F0:01"));
        assertEquals("Twenty Eight Bit Vendor", db.lookup("AA:BB:CC:D0:00:01"));
        assertEquals("Twenty Four Bit Vendor", db.lookup("AA:BB:CC:00:00:01"));
        assertEquals("Twenty Four Bit Vendor", db.lookup("aa-bb-cc-00-00-01"));
        assertEquals("Twenty Four Bit Vendor", db.lookup("aabb.cc00.0001"));
        assertEquals("Vendor, with punctuation (and more)", db.lookup("11:22:33:44:55:66"));
        assertNull(db.lookup("00:00:00:00:00:01"));
        assertNull(db.lookup("AA:BB:CC"));
        assertNull(db.lookup("AA:BB:CC:00:00:0G"));
        assertNull(db.lookup("AA BB CC 00 00 01"));
        assertNull(db.lookup(null));
        assertTrue(MacVendorDb.isLocallyAdministered("02:00:5E:10:00:01"));
        assertTrue(MacVendorDb.isLocallyAdministered("DA:A1:19:00:00:01"));
        assertFalse(MacVendorDb.isLocallyAdministered("D8:21:DA:00:00:01"));
        assertFalse(MacVendorDb.isLocallyAdministered("zz"));
    }

    @Test
    void referenceDataPrefersNmapAndFallsBackToTheBuiltInTable() throws IOException {
        ReferenceData nmap = ReferenceData.of(NmapServicesDb.parse(new StringReader(SERVICES), "test"),
                MacVendorDb.parse(new StringReader(MAC_PREFIXES)));
        assertEquals(Optional.of("alpha"), nmap.serviceName(10, TransportProtocol.TCP));
        assertEquals(Optional.of("ssh"), nmap.serviceName(22, TransportProtocol.TCP), "missing in nmap's file");
        assertEquals(Optional.empty(), nmap.serviceName(22, TransportProtocol.UDP), "the table only knows TCP");
        assertEquals(Optional.of("Vendor, with punctuation (and more)"), nmap.vendorOf("11:22:33:44:55:66"));
        assertEquals(Optional.empty(), nmap.vendorOf("AA:BB:CC:00:00:01"),
                "AA has the locally administered bit: such an address has no registered vendor");
        assertTrue(nmap.fromNmap());
        assertArrayEquals(new int[] {20, 30}, nmap.topPorts().topTcp(2));

        ReferenceData builtIn = ReferenceData.builtIn();
        assertFalse(builtIn.fromNmap());
        assertEquals(Optional.of("https"), builtIn.serviceName(443, TransportProtocol.TCP));
        assertEquals(Optional.empty(), builtIn.vendorOf("00:00:0C:01:02:03"), "no vendors without nmap");
        assertArrayEquals(new int[] {80, 443}, builtIn.topPorts().topTcp(2));
    }

    @Test
    void builtinTableIsConsistent() {
        Set<Integer> seen = new HashSet<>();
        for (BuiltinServices.Entry entry : BuiltinServices.TABLE) {
            assertTrue(entry.port() >= 1 && entry.port() <= 65_535, entry.toString());
            assertTrue(entry.name().matches("[a-z0-9][a-z0-9\\-]*"), entry.toString());
            assertFalse(entry.description().isBlank(), entry.toString());
            seen.add(entry.port());
        }
        assertEquals(BuiltinServices.TABLE.size(), seen.size(), "every port is listed once");
        assertTrue(BuiltinServices.TABLE.size() >= 100);
        assertEquals("ssh", BuiltinServices.nameOf(22));
        assertEquals("https", BuiltinServices.nameOf(443));
        assertEquals("ms-wbt-server", BuiltinServices.nameOf(3389));
        assertNull(BuiltinServices.nameOf(4));
        assertNotNull(BuiltinServices.entry(445));
    }

    @Test
    void builtinTopPorts() {
        BuiltinServices table = new BuiltinServices();
        assertArrayEquals(new int[] {80, 443, 22, 445, 139}, table.topTcp(5));
        int[] top1000 = table.topTcp(1000);
        assertEquals(1000, top1000.length);
        assertEquals(1000, Arrays.stream(top1000).distinct().count());
        assertTrue(Arrays.stream(top1000).anyMatch(port -> port == 8443), "table entries come first");
        assertTrue(Arrays.stream(top1000).anyMatch(port -> port == 7), "then the low ports fill up");
        assertEquals(65_535, table.topTcp(65_535).length);
        assertTrue(table.source().contains("built-in"));
    }

    @Test
    void installedNmapFilesCanBeReadInPlace() throws IOException {
        Optional<NmapInstallation> nmap = NmapLocator.ofSystem().locate("").installation();
        Assumptions.assumeTrue(nmap.isPresent(), "nmap is not installed on this machine");
        assertTrue(nmap.get().executable().isAbsolute());
        NmapServicesDb db = NmapServicesDb.load(nmap.get().servicesFile());
        assertEquals(0, db.skippedLines());
        assertTrue(db.size(TransportProtocol.TCP) > 5000);
        assertEquals(80, db.topTcp(1)[0]);
        assertEquals(1000, db.topTcp(1000).length);
        assertEquals("ssh", db.nameOf(22, TransportProtocol.TCP));
        MacVendorDb vendors = MacVendorDb.load(nmap.get().macPrefixesFile());
        assertEquals(0, vendors.skippedLines());
        assertTrue(vendors.size() > 30_000);
        assertEquals("Cisco Systems", vendors.lookup("00:00:0C:01:02:03"));
    }
}
