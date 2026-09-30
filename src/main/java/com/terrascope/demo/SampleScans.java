package com.terrascope.demo;

import com.terrascope.demo.SampleHosts.Stage;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.service.InvalidSpecException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * The scans the sample user ran over the last weeks: different profiles and engines, one
 * cancelled, one failed, and pairs with the same targets so that comparing them shows new and
 * gone devices, opened and closed ports and changed services.
 */
final class SampleScans {

    static final String CAMERAS = "192.168.1.50-51";
    static final String CAMERA_PORTS = "22,23,80,443,554,8000,9000";
    static final String EVERYTHING = SampleNetwork.SUBNET + ", " + SampleNetwork.IPV6_ONLY;

    /**
     * One scan of the history.
     *
     * @param ports     null = the profile's ports
     * @param detailed  how many hosts (by address) the scan finished; -1 = all
     * @param found     how many hosts (by address) the scan discovered; -1 = all
     */
    private record Script(double daysAgo, String profileId, String targets, String ports, ScanEngineKind engine,
                          ScanTiming timing, ScanState state, Duration duration, int detailed, int found,
                          String error) {
    }

    private static final List<Script> SCRIPTS = List.of(
            done(44.3, ScanProfile.PING_SWEEP, SampleNetwork.SUBNET, ScanEngineKind.BUILT_IN, ScanTiming.POLITE, 8),
            done(37.2, ScanProfile.STANDARD, SampleNetwork.SUBNET, ScanEngineKind.BUILT_IN, ScanTiming.POLITE, 171),
            done(29.2, ScanProfile.PING_SWEEP, SampleNetwork.SUBNET, ScanEngineKind.BUILT_IN, ScanTiming.POLITE, 7),
            done(27.1, ScanProfile.QUICK, SampleNetwork.SUBNET, ScanEngineKind.BUILT_IN, ScanTiming.NORMAL, 38),
            done(24.3, ScanProfile.STANDARD, SampleNetwork.SUBNET, ScanEngineKind.BUILT_IN, ScanTiming.POLITE, 164),
            done(22.0, ScanProfile.DEEP, SampleNetwork.NAS, ScanEngineKind.NMAP, ScanTiming.NORMAL, 252),
            new Script(19.4, ScanProfile.STANDARD, SampleNetwork.SUBNET, null, ScanEngineKind.NMAP, ScanTiming.NORMAL,
                    ScanState.FAILED, Duration.ofSeconds(48), 9, 9,
                    "Nmap stopped after 48 seconds: the Wi-Fi connection was lost while it was scanning."),
            done(16.2, ScanProfile.STANDARD, SampleNetwork.SUBNET, ScanEngineKind.BUILT_IN, ScanTiming.POLITE, 183),
            custom(13.1, CAMERAS, CAMERA_PORTS, 4),
            new Script(11.3, ScanProfile.QUICK, SampleNetwork.SUBNET, null, ScanEngineKind.BUILT_IN, ScanTiming.NORMAL,
                    ScanState.CANCELLED, Duration.ofSeconds(17), 11, -1, null),
            done(9.2, ScanProfile.DEEP, EVERYTHING, ScanEngineKind.BUILT_IN, ScanTiming.FAST, 3_492),
            done(6.1, ScanProfile.PING_SWEEP, SampleNetwork.SUBNET, ScanEngineKind.BUILT_IN, ScanTiming.POLITE, 8),
            custom(5.2, CAMERAS, CAMERA_PORTS, 5),
            done(3.1, ScanProfile.DEEP, SampleNetwork.NAS, ScanEngineKind.NMAP, ScanTiming.NORMAL, 247),
            done(1.2, ScanProfile.QUICK, SampleNetwork.IPV6_ONLY, ScanEngineKind.BUILT_IN, ScanTiming.POLITE, 3),
            done(0.09, ScanProfile.STANDARD, SampleNetwork.SUBNET, ScanEngineKind.BUILT_IN, ScanTiming.POLITE, 176));

    private SampleScans() {
    }

    /** The scans, oldest first. */
    static List<ScanResult> create(Instant now, List<SampleDevice> devices) {
        List<ScanResult> results = new ArrayList<>();
        for (int i = 0; i < SCRIPTS.size(); i++) {
            results.add(run(SCRIPTS.get(i), i + 1, now, devices));
        }
        return results;
    }

    /** The moment that lies {@code daysAgo} days before {@code now}. */
    static Instant at(Instant now, double daysAgo) {
        return now.minusMillis(Math.round(daysAgo * 86_400_000d));
    }

    /**
     * The devices a scan of these targets finds at that moment, in the order the scan walks the
     * targets.
     */
    static List<SampleDevice> visible(List<SampleDevice> devices, ScanTargets targets, double daysAgo) {
        return devices.stream()
                .filter(device -> device.presentAt(daysAgo) && targets.covers(device.address()))
                .sorted(Comparator.comparingLong(device -> targets.indexOf(device.address())))
                .toList();
    }

    private static ScanResult run(Script script, int ordinal, Instant now, List<SampleDevice> devices) {
        ScanRequest request = request(script);
        ScanTargets targets;
        ScanPorts ports;
        try {
            targets = ScanTargets.parse(request.targets(), SampleResolver::lookup);
            ports = request.scanPorts() ? ScanPorts.parse(request.ports()) : null;
        } catch (InvalidSpecException e) {
            throw new IllegalStateException("Sample scan " + ordinal + " has an invalid specification", e);
        }
        Instant startedAt = at(now, script.daysAgo());
        List<SampleDevice> visible = visible(devices, targets, script.daysAgo());
        int found = script.found() < 0 ? visible.size() : Math.min(script.found(), visible.size());
        int detailed = script.detailed() < 0 ? found : Math.min(script.detailed(), found);
        List<Host> hosts = new ArrayList<>();
        for (int i = 0; i < found; i++) {
            Instant seenAt = startedAt.plusMillis(script.duration().toMillis() * (i + 1) / (found + 2));
            Stage stage = i < detailed ? Stage.COMPLETE : Stage.DISCOVERED;
            hosts.add(SampleHosts.host(visible.get(i), request, ports, script.daysAgo(), seenAt, stage));
        }
        long scanned = script.state() == ScanState.FAILED
                ? Math.max(found, targets.count() * 2 / 5)
                : targets.count();
        String jobId = UUID.nameUUIDFromBytes(("terrascope-sample-scan-" + ordinal).getBytes(StandardCharsets.UTF_8))
                .toString();
        return new ScanResult(jobId, request, script.state(), startedAt, startedAt.plus(script.duration()), hosts,
                FindingRules.findings(hosts), scanned,
                request.engine() == ScanEngineKind.NMAP ? SampleNetwork.NMAP_VERSION : SampleNetwork.BUILT_IN_VERSION,
                script.error());
    }

    private static ScanRequest request(Script script) {
        ScanProfile profile = ScanProfile.byId(script.profileId());
        ScanRequest request = ScanRequest.of(profile, script.targets(), script.engine(), script.timing());
        if (script.ports() == null) {
            return request;
        }
        return new ScanRequest(request.targets(), script.ports(), request.profileId(), request.engine(),
                request.discoverHosts(), request.scanPorts(), request.detectServices(), request.detectOs(),
                request.timing(), request.extraNmapArguments(), request.publicTargetsConfirmed());
    }

    private static Script done(double daysAgo, String profileId, String targets, ScanEngineKind engine,
                               ScanTiming timing, int seconds) {
        return new Script(daysAgo, profileId, targets, null, engine, timing, ScanState.COMPLETED,
                Duration.ofSeconds(seconds).plusMillis(Math.round(daysAgo * 37) % 1000), -1, -1, null);
    }

    private static Script custom(double daysAgo, String targets, String ports, int seconds) {
        return new Script(daysAgo, ScanProfile.CUSTOM, targets, ports, ScanEngineKind.BUILT_IN, ScanTiming.POLITE,
                ScanState.COMPLETED, Duration.ofSeconds(seconds).plusMillis(420), -1, -1, null);
    }
}
