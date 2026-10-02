package com.terrascope.data;

import com.terrascope.data.DeviceStore.Sighting;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Builds the device inventory of an account from its scans.
 *
 * <p>Every host that is up becomes a sighting of the device it is identified as (see
 * {@link DeviceStore#identify}), or a new device. A scan counts once per device: when two of its
 * hosts are the same device, the first one is recorded. A scan that did not look at ports leaves
 * the known open ports of a device alone.
 *
 * <p>A device that answered is online. A device that did not answer goes offline only when the
 * scan COMPLETED and covered its last known address (see {@link TargetCoverage}): a scan that was
 * cancelled or failed may not have reached it.
 */
final class DeviceInventory {

    /**
     * @param firstSeen devices this scan saw for the first time, in the order of the result
     */
    record Update(List<Device> firstSeen) {
    }

    private final DeviceStore devices;

    DeviceInventory(DeviceStore devices) {
        this.devices = devices;
    }

    /**
     * @param scanId id of the stored scan, or null when the scan is not kept in the history
     */
    Update record(Connection connection, long userId, ScanResult result, Long scanId) throws SQLException {
        Instant finishedAt = result.finishedAt() == null ? result.startedAt() : result.finishedAt();
        Set<Long> answered = new HashSet<>();
        List<Long> created = new ArrayList<>();

        for (Host host : result.hosts()) {
            String address = Addresses.normalise(host.address());
            if (host.status() != Host.Status.UP || address == null || address.isEmpty()) {
                continue;
            }
            Sighting sighting = sighting(result, scanId, host, address, finishedAt);
            Optional<Device> known = devices.identify(connection, userId, address, sighting.mac());
            if (known.isEmpty()) {
                long deviceId = devices.insert(connection, userId, sighting);
                answered.add(deviceId);
                created.add(deviceId);
            } else if (answered.add(known.get().id())) {
                devices.update(connection, userId, known.get(), sighting);
            }
        }
        if (result.state() == ScanState.COMPLETED) {
            markSilentDevicesOffline(connection, userId, result, finishedAt, answered);
        }

        List<Device> firstSeen = new ArrayList<>();
        for (long deviceId : created) {
            devices.byId(connection, userId, deviceId).ifPresent(firstSeen::add);
        }
        return new Update(List.copyOf(firstSeen));
    }

    private void markSilentDevicesOffline(Connection connection, long userId, ScanResult result,
                                          Instant finishedAt, Set<Long> answered) throws SQLException {
        TargetCoverage coverage = TargetCoverage.of(result);
        List<Long> silent = new ArrayList<>();
        for (Map.Entry<Long, String> device
                : devices.addressesOfOnlineDevices(connection, userId, finishedAt).entrySet()) {
            if (!answered.contains(device.getKey()) && coverage.covers(device.getValue())) {
                silent.add(device.getKey());
            }
        }
        devices.markOffline(connection, userId, silent);
    }

    private static Sighting sighting(ScanResult result, Long scanId, Host host, String address,
                                     Instant finishedAt) {
        boolean portsScanned = result.request().scanPorts();
        return new Sighting(
                result.jobId(),
                scanId,
                host.seenAt() == null ? finishedAt : host.seenAt(),
                address,
                MacAddress.normalise(host.mac()),
                blankToNull(host.vendor()),
                host.hostnames().stream().filter(name -> !name.isBlank()).findFirst().orElse(null),
                host.osGuesses().isEmpty() ? null : blankToNull(host.osGuesses().getFirst().family()),
                portsScanned,
                portsScanned ? PortList.openTcpPorts(host) : List.of(),
                host.gateway());
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
