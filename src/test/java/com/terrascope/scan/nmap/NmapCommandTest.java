package com.terrascope.scan.nmap;

import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.scan.spec.IpRange;
import com.terrascope.scan.spec.PortSpec;
import com.terrascope.scan.spec.ResolvedTargets;
import com.terrascope.scan.spec.TargetSpec;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NmapCommandTest {

    private static final String NMAP = "C:\\Program Files (x86)\\Nmap\\nmap.exe";

    private final NmapArgPolicy policy = new NmapArgPolicy(NmapArgPolicyTest.SCRIPTS);

    private static ScanRequest request(String profile, ScanTiming timing) {
        return ScanRequest.of(ScanProfile.byId(profile), "ignored", ScanEngineKind.NMAP, timing);
    }

    private static ResolvedTargets targets(String spec) {
        TargetSpec parsed = TargetSpec.parse(spec);
        return new ResolvedTargets(parsed.ranges(), parsed.ipv6().stream().map(TargetSpec.Typed::value).toList(),
                Map.of());
    }

    private static List<String> args(String line) {
        return Arrays.asList(line.split(" "));
    }

    @Test
    void layout() {
        List<String> extras = policy.validate(args("--open --max-retries 1"));
        List<String> command = NmapCommand.build(NMAP, request(ScanProfile.STANDARD, ScanTiming.POLITE),
                PortSpec.parse("22,80,443", null), new ResolvedTargets(
                        List.of(IpRange.of("192.168.1.10", "192.168.1.12"), IpRange.of("192.168.1.40", "192.168.1.40")),
                        List.of(), Map.of("192.168.1.40", List.of("nas.local"))),
                extras);
        assertEquals(NMAP, command.getFirst());
        assertEquals(NmapCommand.ENGINE_OPTIONS, command.subList(1, 1 + NmapCommand.ENGINE_OPTIONS.size()));
        int endOfOptions = command.indexOf("--");
        assertEquals(List.of("192.168.1.10/31", "192.168.1.12/32", "192.168.1.40/32"),
                command.subList(endOfOptions + 1, command.size()), "host names are replaced by what they resolved to");
        assertEquals(List.of(NMAP, "-oX", "-", "--no-stylesheet", "--stats-every", "1s", "-v", "--noninteractive",
                "-sT", "-sV", "--version-light", "-T3", "--max-rate", "150", "--max-hostgroup", "8", "--host-timeout",
                "10m", "-p", "22,80,443", "--open", "--max-retries", "1", "--", "192.168.1.10/31", "192.168.1.12/32",
                "192.168.1.40/32"), command);
        assertEquals(1, command.stream().filter(argument -> argument.equals("-oX")).count());
        command.subList(endOfOptions + 1, command.size()).forEach(target -> assertFalse(target.startsWith("-")));
    }

    @Test
    void pingSweepScansNoPorts() {
        List<String> command = NmapCommand.build(NMAP, request(ScanProfile.PING_SWEEP, ScanTiming.NORMAL), null,
                targets("192.168.1.0/24"), List.of());
        assertTrue(command.contains("-sn"));
        assertFalse(command.contains("-p"));
        assertFalse(command.contains("-sT"));
        assertTrue(command.containsAll(List.of("-T3", "--max-rate", "500")));
        assertEquals(List.of("192.168.1.1/32", "192.168.1.2/31", "192.168.1.4/30", "192.168.1.8/29", "192.168.1.16/28",
                "192.168.1.32/27", "192.168.1.64/26", "192.168.1.128/26", "192.168.1.192/27", "192.168.1.224/28",
                "192.168.1.240/29", "192.168.1.248/30", "192.168.1.252/31", "192.168.1.254/32"),
                command.subList(command.indexOf("--") + 1, command.size()));
    }

    @Test
    void deepScanAsksForOsDetectionAndWithoutDiscoveryForPn() {
        ScanRequest deep = request(ScanProfile.DEEP, ScanTiming.FAST);
        ScanRequest noDiscovery = new ScanRequest("x", "1-65535", ScanProfile.DEEP, ScanEngineKind.NMAP, false, true,
                true, true, ScanTiming.FAST, List.of(), false);
        List<String> command = NmapCommand.build(NMAP, noDiscovery, PortSpec.parse("1-65535", null),
                targets("127.0.0.1"), List.of());
        assertTrue(command.containsAll(List.of("-sT", "-Pn", "-sV", "-O", "--osscan-limit", "-T4", "--max-rate", "2000",
                "--max-retries", "1", "--max-hostgroup", "32", "-p", "1-65535")));
        assertTrue(NmapCommand.needsRawPackets(deep, List.of()));
        assertFalse(NmapCommand.needsRawPackets(request(ScanProfile.STANDARD, ScanTiming.FAST), List.of()));
        assertTrue(NmapCommand.needsRawPackets(request(ScanProfile.STANDARD, ScanTiming.FAST), List.of("-sS")));
    }

    @Test
    void userOptionsReplaceTheirCounterpartsOneByOne() {
        List<String> accepted = policy.validate(args("-sS -T4 --max-rate 50 --version-all"));
        List<String> command = NmapCommand.build(NMAP, request(ScanProfile.STANDARD, ScanTiming.POLITE),
                PortSpec.parse("1-100", null), targets("127.0.0.1"), accepted);
        assertFalse(command.contains("-sT"), "a scan type replaces -sT");
        assertFalse(command.contains("-T3"), "a template replaces the engine's");
        assertFalse(command.contains("--version-light"));
        assertEquals(1, command.stream().filter(argument -> argument.equals("--max-rate")).count());
        assertEquals("50", command.get(command.indexOf("--max-rate") + 1));
        assertTrue(command.containsAll(List.of("--max-retries", "--max-hostgroup", "--host-timeout", "-p", "1-100")));
        assertTrue(NmapCommand.userSetsPace(accepted));
        assertFalse(NmapCommand.userSetsPace(policy.validate(args("--open -sV"))));
        assertTrue(NmapCommand.userSetsPace(policy.validate(args("--max-retries=3"))));
    }

    @Test
    void ipv6TargetsGetTheirFlagAndFamiliesCannotBeMixed() {
        List<String> command = NmapCommand.build(NMAP, request(ScanProfile.QUICK, ScanTiming.POLITE),
                PortSpec.parse("80", null), targets("::1"), List.of());
        assertTrue(command.contains("-6"));
        assertEquals("::1", command.getLast());
        assertThrows(IllegalArgumentException.class, () -> NmapCommand.build(NMAP,
                request(ScanProfile.QUICK, ScanTiming.POLITE), PortSpec.parse("80", null), targets("127.0.0.1,::1"),
                List.of()));
    }

    @Test
    void paceTable() {
        assertEquals(new NmapPace("-T3", 2, 150, 8), NmapPace.of(ScanTiming.POLITE));
        assertEquals(new NmapPace("-T3", 2, 500, 16), NmapPace.of(ScanTiming.NORMAL));
        assertEquals(new NmapPace("-T4", 1, 2_000, 32), NmapPace.of(ScanTiming.FAST));
        assertEquals(Duration.ofMinutes(10), NmapPace.of(ScanTiming.POLITE).hostTimeout(100));
        assertEquals(Duration.ofSeconds(2 * 65_535L * 3 * 8 / 150), NmapPace.of(ScanTiming.POLITE).hostTimeout(65_535));
        assertTrue(NmapPace.of(ScanTiming.FAST).estimate(256, 1000, true, true, false)
                .compareTo(NmapPace.of(ScanTiming.POLITE).estimate(256, 1000, true, true, false)) < 0);
        assertEquals(Duration.ofSeconds(5 + 1 + (100 * 3 + 149) / 150 + (4 * 8 + 3) / 4),
                NmapPace.of(ScanTiming.POLITE).estimate(1, 100, false, true, false));
    }
}
