package com.terrascope.demo;

import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanPlan;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.service.InvalidSpecException;
import com.terrascope.service.InvalidSpecException.Field;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScanSpecTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "192.168.1.0/24                          | 254",
            "192.168.1.10                            | 1",
            "192.168.1.10-20                         | 11",
            "192.168.1.10-192.168.1.12               | 3",
            "192.168.1.1, 192.168.1.5                | 2",
            "192.168.1.1-3, 192.168.1.2              | 3",
            "diskstation.lan                         | 1",
            "DiskStation                             | 1",
            "fd3a:6c1f:9b2e:0:f65c:89ff:fe4b:7d10    | 1",
            "192.168.1.0/24, fd3a:6c1f:9b2e::1       | 255",
            "10.0.0-1.1-2                            | 4",
            "192.168.1.0/31                          | 2",
    })
    void validTargets(String targets, long count) throws InvalidSpecException {
        assertEquals(count, ScanTargets.parse(targets, SampleResolver::lookup).count());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "192.168.1.300                 | 0  | 192.168.1.300",
            "192.168.1.1, 10.0.0.999       | 13 | 10.0.0.999",
            "192.168.1.1,,192.168.1.2      | 12 | ",
            "192.168.1.20-10               | 0  | 192.168.1.20-10",
            "no-such-host.lan              | 0  | no-such-host.lan",
            "10.0.0.0/8                    | 0  | 10.0.0.0/8",
            "192.168.1.0/33                | 0  | 192.168.1.0/33",
            "192.168.1.1 192.168.1.2       | 0  | 192.168.1.1 192.168.1.2",
            "fd00::/64                     | 0  | fd00::/64",
            "192.168.1.1, fe80::zz         | 13 | fe80::zz",
    })
    void invalidTargets(String targets, int position, String token) {
        InvalidSpecException problem = assertThrows(InvalidSpecException.class,
                () -> ScanTargets.parse(targets, SampleResolver::lookup));
        assertEquals(Field.TARGETS, problem.field());
        assertEquals(position, problem.position(), problem.getMessage());
        assertEquals(token, problem.token());
        assertFalse(problem.advice().isBlank());
    }

    @Test
    void emptyTargetsPointAtTheStart() {
        InvalidSpecException problem = assertThrows(InvalidSpecException.class,
                () -> ScanTargets.parse("   ", SampleResolver::lookup));
        assertEquals(0, problem.position());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "22,80        | 2",
            "1-1024       | 1024",
            "top100       | 100",
            "top1000      | 1000",
            "TOP1000      | 1000",
            "all          | 65535",
            "22, 80-90    | 12",
            "-100         | 100",
            "65000-       | 536",
            "22,22,22     | 1",
    })
    void validPorts(String ports, int count) throws InvalidSpecException {
        assertEquals(count, ScanPorts.parse(ports).count());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "22,abc     | 3 | abc",
            "70000      | 0 | 70000",
            "80-20      | 0 | 80-20",
            "22, ,80    | 3 | ",
            "top0       | 0 | top0",
            "0          | 0 | 0",
            "443,8o8o   | 4 | 8o8o",
    })
    void invalidPorts(String ports, int position, String token) {
        InvalidSpecException problem = assertThrows(InvalidSpecException.class, () -> ScanPorts.parse(ports));
        assertEquals(Field.PORTS, problem.field());
        assertEquals(position, problem.position(), problem.getMessage());
        assertEquals(token, problem.token());
    }

    @Test
    void planDescribesTheScan() throws InvalidSpecException {
        ScanPlan plan = ScanPlanner.plan(ScanRequest.of(ScanProfile.byId(ScanProfile.STANDARD), "192.168.1.0/24",
                ScanEngineKind.BUILT_IN, ScanTiming.POLITE)).plan();
        assertEquals(254, plan.hostCount());
        assertEquals(1000, plan.portCount());
        assertTrue(plan.publicTargets().isEmpty());
        assertTrue(plan.estimatedDuration().toSeconds() > 60 && plan.estimatedDuration().toMinutes() < 10,
                plan.estimatedDuration().toString());
        assertTrue(plan.commandLine().isEmpty());
    }

    @Test
    void nmapPlanShowsItsCommandLineAndTheRightsWarning() throws InvalidSpecException {
        ScanRequest request = ScanRequest.of(ScanProfile.byId(ScanProfile.DEEP), "192.168.1.10, scanme.nmap.org",
                ScanEngineKind.NMAP, ScanTiming.NORMAL);
        ScanPlan plan = ScanPlanner.plan(request).plan();
        assertEquals(List.of("scanme.nmap.org"), plan.publicTargets());
        assertTrue(plan.warnings().contains(ScanPlanner.OS_NEEDS_ADMIN));
        assertEquals(SampleNetwork.NMAP_PATH, plan.commandLine().getFirst());
        assertTrue(plan.commandLine().containsAll(List.of("-sT", "-T3", "-p", "1-65535", "-sV", "-O", "-oX", "-")));
        assertEquals(List.of("192.168.1.10", "scanme.nmap.org"),
                plan.commandLine().subList(plan.commandLine().size() - 2, plan.commandLine().size()));
    }

    @Test
    void publicAddressesAreDetected() throws InvalidSpecException {
        assertEquals(List.of("8.8.8.8"), ScanTargets.parse("192.168.1.1, 8.8.8.8", SampleResolver::lookup).publicTargets());
        assertEquals(List.of("2001:db8::1"), ScanTargets.parse("2001:db8::1", SampleResolver::lookup).publicTargets());
        assertTrue(ScanTargets.parse("10.1.2.3, 172.16.0.1, 127.0.0.1, 169.254.1.1", SampleResolver::lookup)
                .publicTargets().isEmpty());
    }

    @Test
    void nmapArgumentsPassAnAllowList() {
        ScanRequest base = ScanRequest.of(ScanProfile.byId(ScanProfile.QUICK), "192.168.1.1", ScanEngineKind.NMAP,
                ScanTiming.POLITE);
        ScanRequest writing = new ScanRequest(base.targets(), base.ports(), base.profileId(), base.engine(),
                true, true, false, false, ScanTiming.POLITE, List.of("--reason", "-oN", "out.txt"), false);
        InvalidSpecException problem = assertThrows(InvalidSpecException.class, () -> ScanPlanner.plan(writing));
        assertEquals(Field.NMAP_ARGUMENTS, problem.field());
        assertEquals(1, problem.position());
        assertEquals("-oN", problem.token());
        ScanRequest fine = new ScanRequest(base.targets(), base.ports(), base.profileId(), base.engine(),
                true, true, false, false, ScanTiming.POLITE, List.of("--reason", "--top-ports", "200", "-Pn"), false);
        assertTrue(org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> ScanPlanner.plan(fine)).plan()
                .commandLine().contains("--top-ports"));
    }
}
