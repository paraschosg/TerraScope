package com.terrascope.demo;

import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.inventory.DeviceSighting;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.TransportProtocol;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Everything recorded for one account, held in memory: scans, devices and their sightings,
 * capture summaries, the activity log, tool usage and terminal sessions. The sample history and
 * the live demo services write through the same methods, so the numbers always agree.
 *
 * <p>Thread-safe: every method synchronises on the instance; what it returns is immutable.
 */
final class AccountRecords {

    /** A recorded scan with its parsed targets; {@code targets} is null when they cannot be parsed. */
    record StoredScan(long id, ScanResult result, ScanTargets targets) {

        ScanRecord toRecord() {
            return new ScanRecord(id, result.jobId(), result.startedAt(), result.duration(),
                    result.request().targets(), profileName(result.request().profileId()), result.request().engine(),
                    result.state(), result.hostsUp(), result.openPorts(), result.findings().size());
        }

        boolean covers(String address) {
            return targets != null && targets.covers(address);
        }
    }

    /**
     * A device as recorded.
     *
     * @param known     the user marked the device as known
     * @param sightings newest first
     * @param firstOpen when each TCP port was first found open
     * @param services  the open ports of the latest port scan that saw the device, with what runs on them
     */
    record StoredDevice(
            long id,
            String address,
            String mac,
            String vendor,
            String hostname,
            String label,
            String notes,
            String osFamily,
            List<Integer> openPorts,
            Instant firstSeen,
            Instant lastSeen,
            int timesSeen,
            boolean gateway,
            boolean online,
            boolean known,
            List<DeviceSighting> sightings,
            Map<Integer, Instant> firstOpen,
            List<PortResult> services) {

        static final Duration RECENT = Duration.ofDays(7);

        StoredDevice {
            openPorts = List.copyOf(openPorts);
            sightings = List.copyOf(sightings);
            firstOpen = Map.copyOf(firstOpen);
            services = List.copyOf(services);
        }

        Device toDevice(Instant now) {
            boolean recent = !known && firstSeen.isAfter(now.minus(RECENT));
            return new Device(id, address, mac, vendor, hostname, label, notes, osFamily, openPorts, firstSeen,
                    lastSeen, timesSeen, gateway, online, recent);
        }
    }

    /** One stay on a screen. */
    record Visit(String viewId, Instant from, Duration length) {
    }

    /** One terminal; {@code closedAt} is null while it is open. */
    record TerminalUse(String terminalId, Instant openedAt, Instant closedAt, int commands) {
    }

    /** What storing a scan changed. {@code scanId} is 0 when the scan itself was not kept. */
    record ScanStored(long scanId, List<StoredDevice> firstSeen, boolean devicesChanged) {
    }

    private final List<StoredScan> scans = new ArrayList<>();
    private final Map<Long, StoredDevice> devices = new LinkedHashMap<>();
    private final List<CaptureRecord> captures = new ArrayList<>();
    private final List<ActivityEntry> activity = new ArrayList<>();
    private final List<Visit> visits = new ArrayList<>();
    private final Map<String, TerminalUse> terminals = new LinkedHashMap<>();
    private final List<com.terrascope.model.wifi.WifiSurvey> wifiSurveys = new ArrayList<>();
    private long nextScanId = 1;
    private long nextDeviceId = 1;
    private long nextCaptureId = 1;
    private long nextActivityId = 1;

    // Scans ------------------------------------------------------------------------------------

    /**
     * Stores a finished scan the way the recorder does.
     *
     * @param keepScan    the account records scans
     * @param keepDevices the account builds the device inventory
     */
    synchronized ScanStored storeScan(ScanResult result, boolean keepScan, boolean keepDevices) {
        ScanTargets targets = parseTargets(result.request().targets());
        long scanId = 0;
        if (keepScan) {
            scanId = nextScanId++;
            scans.add(new StoredScan(scanId, result, targets));
        }
        List<StoredDevice> firstSeen = new ArrayList<>();
        boolean devicesChanged = false;
        if (keepDevices) {
            Map<Long, Boolean> answered = new HashMap<>();
            for (Host host : result.hosts()) {
                if (host.status() != Host.Status.UP) {
                    continue;
                }
                StoredDevice before = find(host.address(), host.mac()).orElse(null);
                StoredDevice after = merge(before, host, result, scanId);
                devices.put(after.id(), after);
                answered.put(after.id(), true);
                if (before == null) {
                    firstSeen.add(after);
                }
                devicesChanged = true;
            }
            if (result.state() == ScanState.COMPLETED && targets != null) {
                for (StoredDevice device : List.copyOf(devices.values())) {
                    if (!answered.containsKey(device.id()) && device.online() && targets.covers(device.address())) {
                        devices.put(device.id(), withOnline(device, false));
                        devicesChanged = true;
                    }
                }
            }
        }
        return new ScanStored(scanId, firstSeen, devicesChanged);
    }

    /** Oldest first. */
    synchronized List<StoredScan> scans() {
        return List.copyOf(scans);
    }

    synchronized Optional<StoredScan> scan(long scanId) {
        return scans.stream().filter(scan -> scan.id() == scanId).findFirst();
    }

    synchronized Optional<StoredScan> scanByJobId(String jobId) {
        return scans.stream().filter(scan -> scan.result().jobId().equals(jobId)).findFirst();
    }

    /** Removes the scan; sightings that pointed to it point to 0 afterwards. */
    synchronized boolean deleteScan(long scanId) {
        boolean removed = scans.removeIf(scan -> scan.id() == scanId);
        if (removed) {
            for (StoredDevice device : List.copyOf(devices.values())) {
                if (device.sightings().stream().anyMatch(sighting -> sighting.scanId() == scanId)) {
                    List<DeviceSighting> sightings = device.sightings().stream()
                            .map(sighting -> sighting.scanId() == scanId
                                    ? new DeviceSighting(0, sighting.at(), sighting.address(), sighting.openPorts())
                                    : sighting)
                            .toList();
                    devices.put(device.id(), withSightings(device, sightings));
                }
            }
        }
        return removed;
    }

    // Devices ----------------------------------------------------------------------------------

    /** In the order they were first seen. */
    synchronized List<StoredDevice> devices() {
        return List.copyOf(devices.values());
    }

    synchronized Optional<StoredDevice> device(long deviceId) {
        return Optional.ofNullable(devices.get(deviceId));
    }

    /** The device with this MAC when one is given, else the device most recently seen at the address. */
    synchronized Optional<StoredDevice> find(String address, String mac) {
        if (mac != null) {
            return devices.values().stream().filter(device -> mac.equalsIgnoreCase(device.mac())).findFirst();
        }
        return byAddress(address);
    }

    synchronized Optional<StoredDevice> byAddress(String address) {
        return devices.values().stream()
                .filter(device -> device.address().equalsIgnoreCase(address))
                .max(Comparator.comparing(StoredDevice::lastSeen));
    }

    synchronized Optional<StoredDevice> describe(long deviceId, String label, String notes) {
        StoredDevice device = devices.get(deviceId);
        if (device == null) {
            return Optional.empty();
        }
        String cleanLabel = label == null || label.isBlank() ? null : label.trim();
        StoredDevice changed = new StoredDevice(device.id(), device.address(), device.mac(), device.vendor(),
                device.hostname(), cleanLabel, notes == null ? "" : notes.strip(), device.osFamily(),
                device.openPorts(), device.firstSeen(), device.lastSeen(), device.timesSeen(), device.gateway(),
                device.online(), device.known(), device.sightings(), device.firstOpen(), device.services());
        devices.put(deviceId, changed);
        return Optional.of(changed);
    }

    synchronized Optional<StoredDevice> markKnown(long deviceId) {
        StoredDevice device = devices.get(deviceId);
        if (device == null) {
            return Optional.empty();
        }
        StoredDevice changed = new StoredDevice(device.id(), device.address(), device.mac(), device.vendor(),
                device.hostname(), device.label(), device.notes(), device.osFamily(), device.openPorts(),
                device.firstSeen(), device.lastSeen(), device.timesSeen(), device.gateway(), device.online(), true,
                device.sightings(), device.firstOpen(), device.services());
        devices.put(deviceId, changed);
        return Optional.of(changed);
    }

    synchronized boolean forget(long deviceId) {
        return devices.remove(deviceId) != null;
    }

    // Captures ---------------------------------------------------------------------------------

    /** Stores the summary, or replaces the one stored for the same session. */
    synchronized CaptureRecord storeCapture(CaptureSummary summary) {
        for (int i = 0; i < captures.size(); i++) {
            CaptureRecord existing = captures.get(i);
            if (existing.summary().sessionId().equals(summary.sessionId())) {
                String saved = summary.savedFile() != null ? summary.savedFile() : existing.summary().savedFile();
                CaptureRecord replaced = new CaptureRecord(existing.id(), summary.withSavedFile(saved));
                captures.set(i, replaced);
                return replaced;
            }
        }
        CaptureRecord record = new CaptureRecord(nextCaptureId++, summary);
        captures.add(record);
        return record;
    }

    /** Remembers where the session's packets were saved; empty when the session is not recorded. */
    synchronized Optional<CaptureRecord> captureSaved(String sessionId, String file) {
        for (int i = 0; i < captures.size(); i++) {
            CaptureRecord existing = captures.get(i);
            if (existing.summary().sessionId().equals(sessionId)) {
                CaptureRecord replaced = new CaptureRecord(existing.id(), existing.summary().withSavedFile(file));
                captures.set(i, replaced);
                return Optional.of(replaced);
            }
        }
        return Optional.empty();
    }

    /** Oldest first. */
    synchronized List<CaptureRecord> captures() {
        return List.copyOf(captures);
    }

    synchronized boolean deleteCapture(long captureId) {
        return captures.removeIf(record -> record.id() == captureId);
    }

    // Activity, usage, terminals ---------------------------------------------------------------

    synchronized ActivityEntry log(Instant at, ActivityKind kind, String title, String detail, Long referenceId) {
        ActivityEntry entry = new ActivityEntry(nextActivityId++, at, kind, title, detail == null ? "" : detail,
                referenceId);
        activity.add(entry);
        return entry;
    }

    /** In the order they were logged. */
    synchronized List<ActivityEntry> activity() {
        return List.copyOf(activity);
    }

    synchronized void visit(String viewId, Instant from, Duration length) {
        visits.add(new Visit(viewId, from, length));
    }

    synchronized List<Visit> visits() {
        return List.copyOf(visits);
    }

    synchronized void terminalOpened(String terminalId, Instant at) {
        terminals.putIfAbsent(terminalId, new TerminalUse(terminalId, at, null, 0));
    }

    synchronized void terminalCommand(String terminalId, Instant at) {
        TerminalUse use = terminals.getOrDefault(terminalId, new TerminalUse(terminalId, at, null, 0));
        terminals.put(terminalId, new TerminalUse(terminalId, use.openedAt(), use.closedAt(), use.commands() + 1));
    }

    /** @return the finished session */
    synchronized TerminalUse terminalClosed(String terminalId, Instant at, int commands) {
        TerminalUse use = terminals.getOrDefault(terminalId, new TerminalUse(terminalId, at, null, 0));
        TerminalUse closed = new TerminalUse(terminalId, use.openedAt(), at, Math.max(commands, use.commands()));
        terminals.put(terminalId, closed);
        return closed;
    }

    synchronized List<TerminalUse> terminals() {
        return List.copyOf(terminals.values());
    }

    // Everything -------------------------------------------------------------------------------

    /** Deletes scans, devices, capture summaries, activity and usage. */
    synchronized void storeWifi(com.terrascope.model.wifi.WifiSurvey survey) {
        wifiSurveys.add(survey);
    }

    synchronized List<com.terrascope.model.wifi.WifiSurvey> wifiSurveys() {
        return List.copyOf(wifiSurveys);
    }

    synchronized void clear() {
        wifiSurveys.clear();
        scans.clear();
        devices.clear();
        captures.clear();
        activity.clear();
        visits.clear();
        terminals.clear();
    }

    // Internals --------------------------------------------------------------------------------

    private StoredDevice merge(StoredDevice before, Host host, ScanResult result, long scanId) {
        boolean portsKnown = result.request().scanPorts() && host.probedPortCount() > 0;
        List<Integer> open = host.ports().stream()
                .filter(port -> port.state() == PortState.OPEN && port.protocol() == TransportProtocol.TCP)
                .map(PortResult::port)
                .sorted()
                .toList();
        Map<Integer, Instant> firstOpen = new HashMap<>(before == null ? Map.of() : before.firstOpen());
        if (portsKnown) {
            for (int port : open) {
                firstOpen.putIfAbsent(port, host.seenAt());
            }
        }
        List<Integer> openPorts = portsKnown ? open : before == null ? List.of() : before.openPorts();
        List<PortResult> services = portsKnown ? host.openPorts() : before == null ? List.of() : before.services();
        if (portsKnown && before != null && !result.request().detectServices()) {
            services = keepKnownServices(before.services(), host.openPorts());
        }
        List<DeviceSighting> sightings = new ArrayList<>();
        sightings.add(new DeviceSighting(scanId, host.seenAt(), host.address(), portsKnown ? open : List.of()));
        if (before != null) {
            sightings.addAll(before.sightings());
        }
        String hostname = host.hostnames().isEmpty()
                ? before == null ? null : before.hostname()
                : host.hostnames().getFirst();
        String osFamily = host.osGuesses().isEmpty()
                ? before == null ? null : before.osFamily()
                : host.osGuesses().getFirst().family();
        boolean newer = before == null || !host.seenAt().isBefore(before.lastSeen());
        return new StoredDevice(
                before == null ? nextDeviceId++ : before.id(),
                newer ? host.address() : before.address(),
                host.mac() != null ? host.mac() : before == null ? null : before.mac(),
                host.vendor() != null ? host.vendor() : before == null ? null : before.vendor(),
                hostname,
                before == null ? null : before.label(),
                before == null ? "" : before.notes(),
                osFamily,
                openPorts,
                before == null ? host.seenAt() : before.firstSeen(),
                newer ? host.seenAt() : before.lastSeen(),
                (before == null ? 0 : before.timesSeen()) + 1,
                host.gateway() || (before != null && before.gateway()),
                true,
                before != null && before.known(),
                sightings,
                firstOpen,
                services);
    }

    /** A scan without service detection keeps what an earlier scan learned about ports that are still open. */
    private static List<PortResult> keepKnownServices(List<PortResult> known, List<PortResult> open) {
        Map<Integer, PortResult> earlier = new HashMap<>();
        for (PortResult port : known) {
            earlier.put(port.port(), port);
        }
        return open.stream()
                .map(port -> port.service() == null && earlier.containsKey(port.port())
                        ? port.withService(earlier.get(port.port()).service())
                        : port)
                .toList();
    }

    private static StoredDevice withOnline(StoredDevice device, boolean online) {
        return new StoredDevice(device.id(), device.address(), device.mac(), device.vendor(), device.hostname(),
                device.label(), device.notes(), device.osFamily(), device.openPorts(), device.firstSeen(),
                device.lastSeen(), device.timesSeen(), device.gateway(), online, device.known(), device.sightings(),
                device.firstOpen(), device.services());
    }

    private static StoredDevice withSightings(StoredDevice device, List<DeviceSighting> sightings) {
        return new StoredDevice(device.id(), device.address(), device.mac(), device.vendor(), device.hostname(),
                device.label(), device.notes(), device.osFamily(), device.openPorts(), device.firstSeen(),
                device.lastSeen(), device.timesSeen(), device.gateway(), device.online(), device.known(), sightings,
                device.firstOpen(), device.services());
    }

    private static ScanTargets parseTargets(String targets) {
        try {
            return ScanTargets.parse(targets, SampleResolver::lookup);
        } catch (com.terrascope.service.InvalidSpecException unparsable) {
            return null;
        }
    }

    private static String profileName(String profileId) {
        return ScanProfile.builtIn().stream()
                .filter(profile -> profile.id().equals(profileId))
                .map(ScanProfile::name)
                .findFirst()
                .orElse(profileId == null || profileId.isBlank()
                        ? "Custom"
                        : profileId.substring(0, 1).toUpperCase(Locale.ROOT) + profileId.substring(1));
    }
}
