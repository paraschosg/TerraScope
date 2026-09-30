package com.terrascope.scan.net;

import com.terrascope.model.net.Neighbor;
import com.terrascope.scan.Fixtures;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NeighborTableTest {

    private static String arp(String fixture) {
        return Fixtures.text("fixtures/" + fixture, StandardCharsets.ISO_8859_1);
    }

    private static List<String> addresses(List<Neighbor> neighbors) {
        return neighbors.stream().map(Neighbor::address).toList();
    }

    @Test
    void realEnglishArpOutput() {
        List<Neighbor> all = NeighborTable.parseArp(arp("arp-a-en-US.txt"));
        assertEquals(14, all.size());
        Neighbor gateway = all.getFirst();
        assertEquals("192.168.1.1", gateway.address());
        assertEquals("D8:21:DA:00:00:01", gateway.mac());
        assertEquals("DYNAMIC", gateway.state());
        assertEquals("192.168.1.146", gateway.interfaceName(), "arp names the adapter by its address");

        Neighbor wsl = all.stream().filter(n -> n.address().equals("172.30.226.6")).findFirst().orElseThrow();
        assertEquals("172.30.224.1", wsl.interfaceName());

        assertEquals(List.of("192.168.1.1", "192.168.1.207", "172.30.226.6"),
                addresses(NeighborTable.unicastHosts(all)));
    }

    @Test
    void germanArpOutputParsesTheSameWay() {
        List<Neighbor> all = NeighborTable.parseArp(arp("arp-a-de-DE-SYNTHETIC.txt"));
        assertEquals(7, all.size());
        assertEquals("DYNAMIC", all.get(0).state());
        assertEquals("STATIC", all.get(2).state());
        assertEquals("192.0.2.146", all.get(0).interfaceName());
        assertEquals(List.of("192.0.2.1", "192.0.2.207", "198.51.100.6"), addresses(NeighborTable.unicastHosts(all)));
    }

    @Test
    void typeColumnInAnUnknownLanguageOrMangledEncodingDoesNotMatter() {
        String greekMangled = "\r\nΓ¹±Ã: 192.0.2.5 --- 0xb\r\n"
                + "  ´¹µÍ¸       ÆÅÃ¹º®      ¤ÍÀ¿Â\r\n"
                + "  192.0.2.1             02-00-5e-10-00-01     ´Å½±¼¹º®\r\n"
                + "  192.0.2.9             02-00-5e-10-00-09\r\n";
        List<Neighbor> all = NeighborTable.parseArp(greekMangled);
        assertEquals(2, all.size());
        assertEquals("UNKNOWN", all.get(0).state());
        assertEquals("UNKNOWN", all.get(1).state(), "a missing type column is tolerated");
        assertEquals("192.0.2.5", all.get(0).interfaceName());
        assertEquals(2, NeighborTable.unicastHosts(all).size());
    }

    @Test
    void arpNoiseIsIgnored() {
        assertTrue(NeighborTable.parseArp("").isEmpty());
        assertTrue(NeighborTable.parseArp("No ARP Entries Found.\r\n").isEmpty());
        assertTrue(NeighborTable.parseArp("  999.1.1.1   02-00-5e-10-00-01   dynamic\n").isEmpty(), "invalid address");
        assertTrue(NeighborTable.parseArp("  192.0.2.1   02-00-5e-10-00   dynamic\n").isEmpty(), "short MAC");
        assertTrue(NeighborTable.parseArp("  192.0.2.1   zz-00-5e-10-00-01   dynamic\n").isEmpty(), "non hex MAC");
    }

    @Test
    void realPowerShellJson() {
        List<Neighbor> all = NeighborTable.parsePowerShellJson(Fixtures.utf8("fixtures/get-netneighbor-ipv4.json"));
        assertTrue(all.size() >= 20, "rows: " + all.size());
        Neighbor wsl = all.stream().filter(n -> n.address().equals("172.30.226.6")).findFirst().orElseThrow();
        assertEquals("00:15:5D:00:00:01", wsl.mac());
        assertEquals("STALE", wsl.state());
        assertEquals("vEthernet (WSL (Hyper-V firewall))", wsl.interfaceName());
        assertTrue(all.stream().anyMatch(n -> n.state().equals("PERMANENT")));
        List<Neighbor> hosts = NeighborTable.unicastHosts(all);
        hosts.forEach(host -> assertTrue(NeighborTable.isUnicastHost(host), host.toString()));
        assertTrue(hosts.stream().anyMatch(n -> n.address().equals("192.168.1.1")));
        assertTrue(hosts.stream().noneMatch(n -> n.address().startsWith("224.") || n.address().endsWith(".255")));
    }

    @Test
    void powerShellQuirks() {
        List<Neighbor> one = NeighborTable.parsePowerShellJson("{\"ifIndex\":7,\"InterfaceAlias\":\"Ethernet\","
                + "\"IPAddress\":\"192.0.2.1\",\"LinkLayerAddress\":\"02-00-5E-10-00-01\",\"State\":5}");
        assertEquals(1, one.size(), "ConvertTo-Json prints a bare object for a single row");
        assertEquals("REACHABLE", one.getFirst().state());
        assertTrue(NeighborTable.parsePowerShellJson("").isEmpty(), "and nothing at all for an empty table");
        assertTrue(NeighborTable.parsePowerShellJson("  \r\n").isEmpty());
        assertTrue(NeighborTable.parsePowerShellJson("[]").isEmpty());

        List<Neighbor> rows = NeighborTable.parsePowerShellJson(
                "[{\"ifIndex\":7,\"IPAddress\":\"192.0.2.3\",\"LinkLayerAddress\":\"\",\"State\":1},"
                        + "{\"ifIndex\":7,\"IPAddress\":\"192.0.2.4\",\"LinkLayerAddress\":\"00-00-00-00-00-00\",\"State\":0},"
                        + "{\"ifIndex\":7,\"IPAddress\":\"192.0.2.5\",\"LinkLayerAddress\":\"02-00-5E-10-00-05\",\"State\":99},"
                        + "{\"ifIndex\":7,\"InterfaceAlias\":\"Εθερνετ\",\"IPAddress\":\"192.0.2.6\","
                        + "\"LinkLayerAddress\":\"0200.5e10.0006\",\"State\":5}]");
        assertEquals(3, rows.size(), "a row without link-layer address is no neighbour");
        assertEquals("UNREACHABLE", rows.get(0).state());
        assertEquals("UNKNOWN", rows.get(1).state());
        assertEquals("Εθερνετ", rows.get(2).interfaceName(), "non-ASCII adapter names survive (UTF-8 output is forced)");
        assertEquals("02:00:5E:10:00:06", rows.get(2).mac());
        assertEquals(List.of("192.0.2.5", "192.0.2.6"), addresses(NeighborTable.unicastHosts(rows)));
    }

    @Test
    void duplicateRowsKeepTheBestState() {
        List<Neighbor> rows = List.of(
                new Neighbor("192.0.2.1", "02:00:5E:10:00:01", "STALE", "Ethernet"),
                new Neighbor("192.0.2.1", "02:00:5E:10:00:01", "REACHABLE", "Ethernet"),
                new Neighbor("192.0.2.1", "02:00:5E:10:00:01", "PERMANENT", "Ethernet"));
        List<Neighbor> hosts = NeighborTable.unicastHosts(rows);
        assertEquals(1, hosts.size());
        assertEquals("REACHABLE", hosts.getFirst().state());
    }

    @Test
    void presenceNeedsAnAnsweredEntry() {
        assertTrue(NeighborTable.provesPresence(new Neighbor("192.0.2.1", "02:00:5E:10:00:01", "REACHABLE", null)));
        assertTrue(NeighborTable.provesPresence(new Neighbor("192.0.2.1", "02:00:5E:10:00:01", "DYNAMIC", null)));
        assertTrue(NeighborTable.provesPresence(new Neighbor("192.0.2.1", "02:00:5E:10:00:01", "STALE", null)));
        assertFalse(NeighborTable.provesPresence(new Neighbor("192.0.2.1", "02:00:5E:10:00:01", "STATIC", null)));
        assertFalse(NeighborTable.provesPresence(new Neighbor("192.0.2.1", "02:00:5E:10:00:01", "PERMANENT", null)));
        assertFalse(NeighborTable.provesPresence(new Neighbor("192.0.2.1", "02:00:5E:10:00:01", "INCOMPLETE", null)));
        assertFalse(NeighborTable.provesPresence(new Neighbor("192.0.2.1", "02:00:5E:10:00:01", "UNREACHABLE", null)));
    }

    @Test
    void macClassification() {
        assertFalse(NeighborTable.isUnicastHost(new Neighbor("224.0.0.251", "01:00:5E:00:00:FB", "PERMANENT", null)));
        assertFalse(NeighborTable.isUnicastHost(new Neighbor("192.0.2.255", "FF:FF:FF:FF:FF:FF", "PERMANENT", null)));
        assertFalse(NeighborTable.isUnicastHost(new Neighbor("192.0.2.9", "33:33:00:00:00:01", "PERMANENT", null)));
        assertFalse(NeighborTable.isUnicastHost(new Neighbor("127.0.0.1", "02:00:5E:10:00:01", "REACHABLE", null)));
        assertTrue(NeighborTable.isUnicastHost(new Neighbor("192.0.2.9", "02:00:5E:10:00:01", "REACHABLE", null)));
        assertEquals("D8:21:DA:00:00:01", NeighborTable.normaliseMac("d8-21-da-00-00-01"));
        assertEquals("D8:21:DA:00:00:01", NeighborTable.normaliseMac("d821.da00.0001"));
        assertNull(NeighborTable.normaliseMac("d8-21-da"));
        assertNull(NeighborTable.normaliseMac(null));
    }
}
