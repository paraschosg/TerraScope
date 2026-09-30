package com.terrascope.scan.spec;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetAddress;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TargetSpecTest {

    private static final TargetSpec.Options ALL = new TargetSpec.Options(TargetSpec.DEFAULT_MAX_TARGETS, false);

    @Test
    void singleAddress() {
        TargetSpec t = TargetSpec.parse("192.168.1.7");
        assertEquals(1, t.count());
        assertEquals(List.of("192.168.1.7"), t.expandIpv4());
        assertEquals("192.168.1.7", t.toString());
    }

    @Test
    void cidr24SkipsNetworkAndBroadcastByDefault() {
        TargetSpec t = TargetSpec.parse("192.168.1.0/24");
        assertEquals(254, t.count());
        List<String> all = t.expandIpv4();
        assertEquals("192.168.1.1", all.get(0));
        assertEquals("192.168.1.254", all.get(253));
    }

    @Test
    void cidr24CanIncludeNetworkAndBroadcast() {
        TargetSpec t = TargetSpec.parse("192.168.1.0/24", ALL);
        assertEquals(256, t.count());
        assertEquals("192.168.1.0", t.expandIpv4().get(0));
        assertEquals("192.168.1.255", t.expandIpv4().get(255));
    }

    @Test
    void cidrIsNormalisedToItsNetwork() {
        assertEquals(TargetSpec.parse("192.168.1.0/24").ranges(), TargetSpec.parse("192.168.1.77/24").ranges());
    }

    @Test
    void cidr31HasTwoHostsAndCidr32One() {
        assertEquals(List.of("10.0.0.4", "10.0.0.5"), TargetSpec.parse("10.0.0.4/31").expandIpv4());
        assertEquals(List.of("10.0.0.4", "10.0.0.5"), TargetSpec.parse("10.0.0.5/31").expandIpv4());
        assertEquals(List.of("10.0.0.9"), TargetSpec.parse("10.0.0.9/32").expandIpv4());
    }

    @Test
    void cidr30HasTwoUsableHosts() {
        assertEquals(List.of("10.0.0.5", "10.0.0.6"), TargetSpec.parse("10.0.0.4/30").expandIpv4());
        assertEquals(4, TargetSpec.parse("10.0.0.4/30", ALL).count());
    }

    @Test
    void lastOctetRange() {
        TargetSpec t = TargetSpec.parse("192.168.1.10-50");
        assertEquals(41, t.count());
        assertEquals("192.168.1.10", t.expandIpv4().get(0));
        assertEquals("192.168.1.50", t.expandIpv4().get(40));
    }

    @Test
    void fullAddressRangeAcrossThirdOctet() {
        TargetSpec t = TargetSpec.parse("192.168.1.10-192.168.2.20");
        assertEquals(256 - 10 + 21, t.count());
        assertTrue(t.contains(Ipv4.parse("192.168.1.255")));
        assertTrue(t.contains(Ipv4.parse("192.168.2.0")));
        assertFalse(t.contains(Ipv4.parse("192.168.2.21")));
    }

    @Test
    void rangesInSeveralOctets() {
        TargetSpec t = TargetSpec.parse("192.168.1-3.10-12");
        assertEquals(9, t.count());
        assertEquals(List.of("192.168.1.10", "192.168.1.11", "192.168.1.12", "192.168.2.10", "192.168.2.11", "192.168.2.12",
                "192.168.3.10", "192.168.3.11", "192.168.3.12"), t.expandIpv4());
    }

    @Test
    void openEndedOctetRanges() {
        assertEquals(6, TargetSpec.parse("10.0.0.250-").count());
        assertEquals(6, TargetSpec.parse("10.0.0.-5").count());
    }

    @Test
    void commaAndWhitespaceLists() {
        TargetSpec t = TargetSpec.parse(" 192.168.1.1, 192.168.1.5\t192.168.1.9\n10.0.0.0/30 ");
        assertEquals(5, t.count());
    }

    @Test
    void overlappingAndAdjacentEntriesAreMerged() {
        TargetSpec t = TargetSpec.parse("192.168.1.1-10,192.168.1.5-20,192.168.1.21,192.168.1.7");
        assertEquals(1, t.ranges().size());
        assertEquals(21, t.count());
        assertEquals("192.168.1.1-192.168.1.21", t.toString());
    }

    @Test
    void inlineExclusions() {
        TargetSpec t = TargetSpec.parse("192.168.1.0/24,!192.168.1.1,!192.168.1.100-110");
        assertEquals(254 - 1 - 11, t.count());
        assertFalse(t.contains(Ipv4.parse("192.168.1.1")));
        assertFalse(t.contains(Ipv4.parse("192.168.1.105")));
        assertTrue(t.contains(Ipv4.parse("192.168.1.111")));
        // /24 without .0 and .255 is .1-.254; .1 is the first address, so removing it only shortens the range:
        // what is left is .2-.99 and .111-.254
        assertEquals(2, t.ranges().size());
        assertEquals("192.168.1.2-192.168.1.99,192.168.1.111-192.168.1.254", t.toString());
    }

    @Test
    void excludedBlocksAreTakenWhole() {
        TargetSpec t = TargetSpec.parse("10.0.0.0/29 !10.0.0.1 !10.0.0.4/30");
        assertEquals(List.of("10.0.0.2", "10.0.0.3"), t.expandIpv4());
    }

    @Test
    void excludingAHugeNetworkIsCheapAndAllowed() {
        TargetSpec t = TargetSpec.parse("10.1.2.3,192.168.1.1,!10.0.0.0/8");
        assertEquals(List.of("192.168.1.1"), t.expandIpv4());
        assertEquals(List.of(IpRange.of("10.0.0.0", "10.255.255.255")), t.excludedRanges());
    }

    @Test
    void everythingExcludedIsAnError() {
        SpecException e = assertThrows(SpecException.class, () -> TargetSpec.parse("192.168.1.1,!192.168.1.0/24"));
        assertTrue(e.getMessage().contains("excluded"));
    }

    @Test
    void onlyExclusionsIsAnError() {
        assertThrows(SpecException.class, () -> TargetSpec.parse("!192.168.1.1"));
    }

    @Test
    void hostnames() {
        TargetSpec t = TargetSpec.parse("NAS.local, printer-2.lan, my_host, router.example.com.");
        assertEquals(List.of("nas.local", "printer-2.lan", "my_host", "router.example.com"),
                t.hostNames().stream().map(TargetSpec.Typed::value).toList());
        assertEquals("NAS.local", t.hostNames().getFirst().token());
        assertEquals(0, t.hostNames().getFirst().position());
        assertEquals(12, t.hostNames().get(1).position());
        assertEquals(0, t.ipv4Count());
        assertEquals(4, t.count());
    }

    @Test
    void hostnameExclusionAndResolvedAddressExclusion() throws Exception {
        TargetSpec t = TargetSpec.parse("nas.local,printer.local,!printer.local,!192.168.1.50");
        assertEquals(List.of("nas.local"), t.hostNames().stream().map(TargetSpec.Typed::value).toList());
        assertTrue(t.isExcludedName("PRINTER.local"));
        assertTrue(t.isExcluded(InetAddress.getByAddress(new byte[] {(byte) 192, (byte) 168, 1, 50})));
        assertFalse(t.isExcluded(InetAddress.getByAddress(new byte[] {(byte) 192, (byte) 168, 1, 51})));
    }

    @Test
    void ipv6Literals() {
        TargetSpec t = TargetSpec.parse("::1, [fe80::1], 2001:db8:0:0:0:0:0:5");
        assertEquals(3, t.count());
        assertEquals(List.of("::1", "fe80::1", "2001:db8::5"), t.ipv6().stream().map(TargetSpec.Typed::value).toList());
        assertEquals("[fe80::1]", t.ipv6().get(1).token());
        assertEquals(1, TargetSpec.parse("::1, 0:0:0:0:0:0:0:1").count(), "the same address written twice");
    }

    @Test
    void ipv6RangesAreRefused() {
        assertTrue(assertThrows(SpecException.class, () -> TargetSpec.parse("2001:db8::/64")).getMessage().contains("IPv6"));
        assertThrows(SpecException.class, () -> TargetSpec.parse("fe80::1%eth0"));
        assertThrows(SpecException.class, () -> TargetSpec.parse("[::1"));
        assertThrows(SpecException.class, () -> TargetSpec.parse("12345::1::2"));
    }

    @Test
    void hardCapOnExpandedTargets() {
        SpecException e = assertThrows(SpecException.class, () -> TargetSpec.parse("10.0.0.0/8"));
        assertTrue(e.getMessage().contains("16,777,216"), e.getMessage());
        assertTrue(e.getMessage().contains("65,536"), e.getMessage());
        assertEquals("10.0.0.0/8", e.token());
    }

    @Test
    void capCountsTheSumOfAllEntries() {
        String spec = "10.0.0.0/17,10.1.0.0/17,10.2.0.0/17";           // 3 x 32766 > 65536, each one alone is fine
        assertThrows(SpecException.class, () -> TargetSpec.parse(spec));
        assertEquals(3 * 32766, TargetSpec.parse(spec, new TargetSpec.Options(100_000, true)).count());
    }

    @Test
    void capIsCheckedBeforeAnythingIsExpanded() {
        long t0 = System.nanoTime();
        assertThrows(SpecException.class, () -> TargetSpec.parse("0-255.0-255.0-255.0-255"));
        assertThrows(SpecException.class, () -> TargetSpec.parse("0.0.0.0-255.255.255.255"));
        assertThrows(SpecException.class, () -> TargetSpec.parse("0.0.0.0/0"));
        assertTrue((System.nanoTime() - t0) < 200_000_000L, "must fail arithmetically, not by expanding");
    }

    @Test
    void capCanBeLoweredButNotRaisedBeyondTheAbsoluteMaximum() {
        assertThrows(SpecException.class, () -> TargetSpec.parse("192.168.1.0/24", new TargetSpec.Options(100, true)));
        assertThrows(IllegalArgumentException.class, () -> new TargetSpec.Options(TargetSpec.ABSOLUTE_MAX_TARGETS + 1, true));
    }

    @Test
    void a16IsExactlyTheDefaultLimit() {
        assertEquals(65_534, TargetSpec.parse("172.16.0.0/16").count());
        assertEquals(65_536, TargetSpec.parse("172.16.0.0/16", ALL).count());
        assertThrows(SpecException.class, () -> TargetSpec.parse("172.16.0.0/15"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "192.168.1", "192.168.1.256", "192.168.1.1.1", "192.168.01.1", "192.168.1.", ".168.1.1", "1..1.1",
            "192.168.1.0/33", "192.168.1.0/", "192.168.1.0/-1", "192.168.1.0/2x", "192.168.1.0/24/24", "10.0.0.1-5/24",
            "192.168.1.50-10", "192.168.2.1-192.168.1.1", "192.168.1.1-2-3", "192.168.1.-", "-", "10-",
            "-bad.example", "bad-.example", "host!.example", "a..b", "http://example.com", "example.com/24",
            "192.168.1.1;rm -rf", "$(whoami)", "`id`", "a|b", "\"quoted\"", "--script=x", "-iL"})
    void invalidInput(String spec) {
        SpecException e = assertThrows(SpecException.class, () -> TargetSpec.parse(spec), spec);
        assertFalse(e.getMessage().isBlank());
    }

    @Test
    void semicolonIsASeparatorNotACommandSeparator() {
        assertEquals(2, TargetSpec.parse("192.168.1.1;192.168.1.2").count());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", ",", " , , "})
    void emptyInput(String spec) {
        assertThrows(SpecException.class, () -> TargetSpec.parse(spec));
    }

    @Test
    void nullAndOversizedInput() {
        assertThrows(SpecException.class, () -> TargetSpec.parse(null));
        assertThrows(SpecException.class, () -> TargetSpec.parse("a".repeat(5000)));
        assertThrows(SpecException.class, () -> TargetSpec.parse(("h" + "x".repeat(70)) + ".example"));
    }

    @ParameterizedTest
    @CsvSource({
            "192.168.1.0-192.168.1.255, 192.168.1.0/24",
            "10.0.0.5-10.0.0.5,         10.0.0.5/32",
            "10.0.0.1-10.0.0.6,         10.0.0.1/32 10.0.0.2/31 10.0.0.4/31 10.0.0.6/32",
            "10.0.0.0-10.0.1.255,       10.0.0.0/23"})
    void rangesBecomeMinimalCidrListsForNmap(String range, String expected) {
        String[] ends = range.split("-");
        assertEquals(List.of(expected.split(" ")), IpRange.of(ends[0], ends[1]).toCidrs());
    }

    @Test
    void nmapTargetsNeverStartWithADash() {
        TargetSpec t = TargetSpec.parse("192.168.1.10-192.168.2.20,::1,!192.168.1.20");
        ResolvedTargets targets = new ResolvedTargets(t.ranges(), List.of("::1"), Map.of());
        for (String argument : targets.toNmapArguments()) {
            assertFalse(argument.startsWith("-"), argument);
            assertTrue(argument.matches("[A-Za-z0-9_.:/\\-]+"), argument);
        }
        long covered = 0;
        for (String argument : targets.toNmapArguments()) {
            if (argument.contains("/")) {
                covered += TargetSpec.parse(argument, ALL).count();
            }
        }
        assertEquals(t.ipv4Count(), covered, "the CIDR blocks cover exactly the same addresses");
    }

    @Test
    void positionsAndTokensNameTheOffendingTarget() {
        SpecException badAddress = assertThrows(SpecException.class,
                () -> TargetSpec.parse("192.168.1.1, 192.168.1.300 ,nas.local"));
        assertEquals("192.168.1.300", badAddress.token());
        assertEquals(13, badAddress.position());
        SpecException badName = assertThrows(SpecException.class, () -> TargetSpec.parse("  10.0.0.1 bad!name"));
        assertEquals("bad!name", badName.token());
        assertEquals(9, badName.position(), "positions count in the trimmed text");
        SpecException tooWide = assertThrows(SpecException.class, () -> TargetSpec.parse("10.0.0.1,10.0.0.0/8"));
        assertEquals(9, tooWide.position());
        SpecException empty = assertThrows(SpecException.class, () -> TargetSpec.parse("   "));
        assertEquals(-1, empty.position());
        assertEquals(null, empty.token());
    }

    @Test
    void addressSpace() {
        for (String local : List.of("10.1.2.3", "172.16.0.1", "192.168.1.1", "127.0.0.1", "169.254.3.4", "100.64.0.1",
                "::1", "fe80::1", "fd12:3456::1", "fc00::1")) {
            assertFalse(AddressSpace.isPublic(InetAddress.ofLiteral(local)), local);
        }
        for (String open : List.of("8.8.8.8", "172.32.0.1", "100.128.0.1", "224.0.0.251", "255.255.255.255",
                "2001:db8::1", "2606:4700::1111")) {
            assertTrue(AddressSpace.isPublic(InetAddress.ofLiteral(open)), open);
        }
        assertEquals(List.of(IpRange.of("172.32.0.0", "172.32.0.255"), IpRange.of("192.169.0.0", "192.169.0.1")),
                AddressSpace.publicParts(IpRange.merge(List.of(IpRange.of("172.31.255.0", "172.32.0.255"),
                        IpRange.of("192.168.255.250", "192.169.0.1")))));
    }

    @Test
    void canonicalAddresses() {
        assertEquals("::1", Addresses.canonical("0:0:0:0:0:0:0:1"));
        assertEquals("2001:db8::1:0:0:1", Addresses.canonical("2001:0DB8:0:0:1:0:0:1"), "the first longest run wins");
        assertEquals("2001:db8:0:1:1:1:1:1", Addresses.canonical("2001:db8:0:1:1:1:1:1"), "one zero group stays");
        assertEquals("192.168.1.9", Addresses.canonical("192.168.1.9"));
        assertEquals("printer.lan", Addresses.canonical("printer.lan"));
        List<String> sorted = new java.util.ArrayList<>(List.of("192.168.1.10", "::1", "192.168.1.9", "zeta", "10.0.0.1"));
        sorted.sort(Addresses.BY_VALUE);
        assertEquals(List.of("10.0.0.1", "192.168.1.9", "192.168.1.10", "::1", "zeta"), sorted);
    }

    @Test
    void lazyIterationMatchesExpansion() {
        TargetSpec t = TargetSpec.parse("10.0.0.1-3,10.0.5.0/30,!10.0.0.2");
        List<String> viaIterator = new java.util.ArrayList<>();
        for (long value : TargetSpec.addressesOf(t.ranges())) {
            viaIterator.add(Ipv4.format(value));
        }
        assertEquals(List.of("10.0.0.1", "10.0.0.3", "10.0.5.1", "10.0.5.2"), viaIterator);
        assertEquals(viaIterator, t.expandIpv4());
    }

    @Test
    void ipv4Helpers() {
        assertEquals("192.168.1.0/24", Ipv4.cidrOf(Ipv4.parse("192.168.1.146"), 24));
        assertEquals("172.30.224.0/20", Ipv4.cidrOf(Ipv4.parse("172.30.224.1"), 20));
        assertEquals("0.0.0.0/0", Ipv4.cidrOf(Ipv4.parse("8.8.8.8"), 0));
        assertEquals("255.255.255.255", Ipv4.format(Ipv4.MAX));
        assertTrue(Ipv4.isPrivate(Ipv4.parse("10.255.0.1")));
        assertTrue(Ipv4.isPrivate(Ipv4.parse("172.16.0.1")));
        assertTrue(Ipv4.isPrivate(Ipv4.parse("172.31.255.254")));
        assertFalse(Ipv4.isPrivate(Ipv4.parse("172.32.0.1")));
        assertTrue(Ipv4.isPrivate(Ipv4.parse("192.168.0.1")));
        assertFalse(Ipv4.isPrivate(Ipv4.parse("192.169.0.1")));
        assertTrue(Ipv4.isLinkLocal(Ipv4.parse("169.254.1.1")));
        assertTrue(Ipv4.isCgnat(Ipv4.parse("100.64.0.1")));
        assertTrue(Ipv4.isCgnat(Ipv4.parse("100.127.255.254")));
        assertFalse(Ipv4.isCgnat(Ipv4.parse("100.128.0.1")));
        assertTrue(Ipv4.isMulticastOrBroadcast(Ipv4.parse("224.0.0.251")));
        assertEquals(Ipv4.parse("192.168.1.255"), Ipv4.broadcast(Ipv4.parse("192.168.1.7"), 24));
    }
}
