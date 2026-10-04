package com.terrascope.data;

import com.terrascope.model.inventory.Device;
import com.terrascope.model.inventory.DeviceSighting;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Devices and their sightings as stored. Every query is limited to one account.
 *
 * <p>A device is identified by its MAC address when the host that was seen had one, otherwise
 * it is the device most recently seen at the host's address: {@link #identify} is that rule,
 * for the recorder and for look-ups alike.
 */
public final class DeviceStore {

    /**
     * What one scan saw of one device.
     *
     * @param scanId       id of the scan in the history, or null when the scan is not kept
     * @param mac          in stored form (see {@link MacAddress}), or null
     * @param portsScanned false when the scan did not look at ports; {@code openPorts} is then empty
     *                     and says nothing
     */
    record Sighting(
            String jobId,
            Long scanId,
            Instant at,
            String address,
            String mac,
            String vendor,
            String hostname,
            String osFamily,
            boolean portsScanned,
            List<Integer> openPorts,
            boolean gateway) {
    }

    /** A device counts as new for this long after it was first seen, unless marked as known. */
    static final Duration RECENT = Duration.ofDays(7);

    private static final String COLUMNS = """
            id, address, mac, vendor, hostname, label, notes, os_family, open_ports, first_seen, last_seen,
            times_seen, gateway, online, known""";

    private final Clock clock;

    public DeviceStore(Clock clock) {
        this.clock = clock;
    }

    public Optional<Device> byId(Connection connection, long userId, long deviceId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT " + COLUMNS + " FROM devices WHERE user_id = ? AND id = ?")) {
            select.setLong(1, userId);
            select.setLong(2, deviceId);
            return devices(select).stream().findFirst();
        }
    }

    /** The device most recently seen among those whose last known address is {@code address}. */
    public Optional<Device> mostRecentAt(Connection connection, long userId, String address) throws SQLException {
        String wanted = Addresses.normalise(address);
        if (wanted == null || wanted.isEmpty()) {
            return Optional.empty();
        }
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT " + COLUMNS + " FROM devices WHERE user_id = ? AND address = ?"
                        + " ORDER BY last_seen DESC, id DESC LIMIT 1")) {
            select.setLong(1, userId);
            select.setString(2, wanted);
            return devices(select).stream().findFirst();
        }
    }

    /**
     * The device a host with this address and MAC is recorded as: the device with that MAC when
     * the host has one, else the device most recently seen at the address.
     */
    public Optional<Device> identify(Connection connection, long userId, String address, String mac)
            throws SQLException {
        String wanted = MacAddress.normalise(mac);
        if (wanted == null) {
            return mostRecentAt(connection, userId, address);
        }
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT " + COLUMNS + " FROM devices WHERE user_id = ? AND mac = ?")) {
            select.setLong(1, userId);
            select.setString(2, wanted);
            return devices(select).stream().findFirst();
        }
    }

    /** How many devices the account has seen. */
    public long count(Connection connection, long userId) throws SQLException {
        return Rows.countOf(connection, "devices", userId);
    }

    /**
     * Most recently seen first.
     *
     * @param query matches address, MAC, vendor, hostname, label and notes; blank = all
     */
    public List<Device> list(Connection connection, long userId, String query) throws SQLException {
        boolean all = SearchPattern.matchesAll(query);
        String sql = "SELECT " + COLUMNS + " FROM devices WHERE user_id = ?"
                + (all ? "" : """
                 AND (address LIKE ? ESCAPE '\\' OR mac LIKE ? ESCAPE '\\' OR vendor LIKE ? ESCAPE '\\'
                      OR hostname LIKE ? ESCAPE '\\' OR label LIKE ? ESCAPE '\\' OR notes LIKE ? ESCAPE '\\')""")
                + " ORDER BY last_seen DESC, id DESC";
        try (PreparedStatement select = connection.prepareStatement(sql)) {
            select.setLong(1, userId);
            if (!all) {
                String pattern = SearchPattern.containing(query);
                for (int index = 2; index <= 7; index++) {
                    select.setString(index, pattern);
                }
            }
            return devices(select);
        }
    }

    /** Devices seen at or after {@code since}, most recently seen first. */
    public List<Device> seenSince(Connection connection, long userId, Instant since) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT " + COLUMNS + " FROM devices WHERE user_id = ? AND last_seen >= ?"
                        + " ORDER BY last_seen DESC, id DESC")) {
            select.setLong(1, userId);
            select.setLong(2, EpochNanos.of(since));
            return devices(select);
        }
    }

    /**
     * Ports first found open at or after {@code since} on devices that were first seen before it:
     * open in a sighting of the period and in none before it, counted once per device and port.
     */
    public long newlyOpenPorts(Connection connection, long userId, Instant since) throws SQLException {
        long start = EpochNanos.of(since);
        Map<Long, Set<Integer>> openBefore = new HashMap<>();
        Map<Long, Set<Integer>> openSince = new HashMap<>();
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT s.device_id, s.seen_at, s.open_ports
                FROM device_sightings s JOIN devices d ON d.id = s.device_id
                WHERE s.user_id = ? AND d.user_id = s.user_id
                  AND d.first_seen < ? AND d.last_seen >= ? AND s.ports_scanned = 1""")) {
            select.setLong(1, userId);
            select.setLong(2, start);
            select.setLong(3, start);
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    Map<Long, Set<Integer>> side = rows.getLong("seen_at") < start ? openBefore : openSince;
                    side.computeIfAbsent(rows.getLong("device_id"), id -> new HashSet<>())
                            .addAll(PortList.decode(rows.getString("open_ports")));
                }
            }
        }
        long newlyOpen = 0;
        for (Map.Entry<Long, Set<Integer>> device : openSince.entrySet()) {
            Set<Integer> ports = device.getValue();
            ports.removeAll(openBefore.getOrDefault(device.getKey(), Set.of()));
            newlyOpen += ports.size();
        }
        return newlyOpen;
    }

    /** Newest first. */
    public List<DeviceSighting> sightings(Connection connection, long userId, long deviceId, int limit)
            throws SQLException {
        if (limit <= 0) {
            return List.of();
        }
        List<DeviceSighting> sightings = new ArrayList<>();
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT scan_id, seen_at, address, open_ports FROM device_sightings
                WHERE user_id = ? AND device_id = ?
                ORDER BY seen_at DESC, id DESC LIMIT ?""")) {
            select.setLong(1, userId);
            select.setLong(2, deviceId);
            select.setInt(3, limit);
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    sightings.add(new DeviceSighting(
                            rows.getLong("scan_id"),
                            EpochNanos.toInstant(rows.getLong("seen_at")),
                            rows.getString("address"),
                            PortList.decode(rows.getString("open_ports"))));
                }
            }
        }
        return sightings;
    }

    /** Stores a device that was seen for the first time, with that sighting. */
    long insert(Connection connection, long userId, Sighting first) throws SQLException {
        long deviceId;
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO devices (user_id, address, mac, vendor, hostname, os_family, open_ports,
                                     first_seen, last_seen, times_seen, gateway, online)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, 1)""", Statement.RETURN_GENERATED_KEYS)) {
            insert.setLong(1, userId);
            insert.setString(2, first.address());
            insert.setString(3, first.mac());
            insert.setString(4, first.vendor());
            insert.setString(5, first.hostname());
            insert.setString(6, first.osFamily());
            insert.setString(7, PortList.encode(first.openPorts()));
            insert.setLong(8, EpochNanos.of(first.at()));
            insert.setLong(9, EpochNanos.of(first.at()));
            insert.setBoolean(10, first.gateway());
            insert.executeUpdate();
            try (ResultSet keys = insert.getGeneratedKeys()) {
                keys.next();
                deviceId = keys.getLong(1);
            }
        }
        addSighting(connection, userId, deviceId, first);
        return deviceId;
    }

    /**
     * Adds what a scan saw to a device that is already known. What describes the device now
     * (address, name, open ports, online) only changes when the sighting is the newest one.
     *
     * @return false, and nothing changed, when that job was already recorded for the device
     */
    boolean update(Connection connection, long userId, Device known, Sighting sighting) throws SQLException {
        if (!addSighting(connection, userId, known.id(), sighting)) {
            return false;
        }
        boolean newest = !sighting.at().isBefore(known.lastSeen());
        try (PreparedStatement update = connection.prepareStatement("""
                UPDATE devices
                SET address = ?, vendor = ?, hostname = ?, os_family = ?, open_ports = ?, first_seen = ?,
                    last_seen = ?, times_seen = times_seen + 1, gateway = ?, online = ?
                WHERE user_id = ? AND id = ?""")) {
            update.setString(1, newest ? sighting.address() : known.address());
            update.setString(2, newest ? either(sighting.vendor(), known.vendor())
                    : either(known.vendor(), sighting.vendor()));
            update.setString(3, newest ? either(sighting.hostname(), known.hostname())
                    : either(known.hostname(), sighting.hostname()));
            update.setString(4, newest ? either(sighting.osFamily(), known.osFamily())
                    : either(known.osFamily(), sighting.osFamily()));
            update.setString(5, PortList.encode(
                    newest && sighting.portsScanned() ? sighting.openPorts() : known.openPorts()));
            update.setLong(6, EpochNanos.of(earlier(known.firstSeen(), sighting.at())));
            update.setLong(7, EpochNanos.of(newest ? sighting.at() : known.lastSeen()));
            update.setBoolean(8, known.gateway() || sighting.gateway());
            update.setBoolean(9, newest || known.online());
            update.setLong(10, userId);
            update.setLong(11, known.id());
            update.executeUpdate();
        }
        return true;
    }

    /** The devices that count as online and were last seen no later than {@code until}: id and address. */
    Map<Long, String> addressesOfOnlineDevices(Connection connection, long userId, Instant until)
            throws SQLException {
        Map<Long, String> addresses = new HashMap<>();
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT id, address FROM devices WHERE user_id = ? AND online = 1 AND last_seen <= ?")) {
            select.setLong(1, userId);
            select.setLong(2, EpochNanos.of(until));
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    addresses.put(rows.getLong(1), rows.getString(2));
                }
            }
        }
        return addresses;
    }

    void markOffline(Connection connection, long userId, Collection<Long> deviceIds) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE devices SET online = 0 WHERE user_id = ? AND id = ?")) {
            for (long deviceId : deviceIds) {
                update.setLong(1, userId);
                update.setLong(2, deviceId);
                update.addBatch();
            }
            update.executeBatch();
        }
    }

    /** @return false when this account has no such device */
    public boolean describe(Connection connection, long userId, long deviceId, String label, String notes)
            throws SQLException {
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE devices SET label = ?, notes = ? WHERE user_id = ? AND id = ?")) {
            update.setString(1, label);
            update.setString(2, notes);
            update.setLong(3, userId);
            update.setLong(4, deviceId);
            return update.executeUpdate() > 0;
        }
    }

    /** @return false when this account has no such device */
    public boolean markKnown(Connection connection, long userId, long deviceId) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE devices SET known = 1 WHERE user_id = ? AND id = ?")) {
            update.setLong(1, userId);
            update.setLong(2, deviceId);
            return update.executeUpdate() > 0;
        }
    }

    /** Removes the device and its sightings. */
    public boolean forget(Connection connection, long userId, long deviceId) throws SQLException {
        try (PreparedStatement delete = connection.prepareStatement(
                "DELETE FROM devices WHERE user_id = ? AND id = ?")) {
            delete.setLong(1, userId);
            delete.setLong(2, deviceId);
            return delete.executeUpdate() > 0;
        }
    }

    public void deleteAll(Connection connection, long userId) throws SQLException {
        try (PreparedStatement delete = connection.prepareStatement("DELETE FROM devices WHERE user_id = ?")) {
            delete.setLong(1, userId);
            delete.executeUpdate();
        }
    }

    private static boolean addSighting(Connection connection, long userId, long deviceId, Sighting sighting)
            throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO device_sightings (device_id, user_id, job_id, scan_id, seen_at, address,
                                              ports_scanned, open_ports)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (device_id, job_id) DO NOTHING""")) {
            insert.setLong(1, deviceId);
            insert.setLong(2, userId);
            insert.setString(3, sighting.jobId());
            insert.setObject(4, sighting.scanId());
            insert.setLong(5, EpochNanos.of(sighting.at()));
            insert.setString(6, sighting.address());
            insert.setBoolean(7, sighting.portsScanned());
            insert.setString(8, PortList.encode(sighting.openPorts()));
            return insert.executeUpdate() > 0;
        }
    }

    private List<Device> devices(PreparedStatement select) throws SQLException {
        Instant recentSince = clock.instant().minus(RECENT);
        List<Device> devices = new ArrayList<>();
        try (ResultSet rows = select.executeQuery()) {
            while (rows.next()) {
                Instant firstSeen = EpochNanos.toInstant(rows.getLong("first_seen"));
                devices.add(new Device(
                        rows.getLong("id"),
                        rows.getString("address"),
                        rows.getString("mac"),
                        rows.getString("vendor"),
                        rows.getString("hostname"),
                        rows.getString("label"),
                        rows.getString("notes"),
                        rows.getString("os_family"),
                        PortList.decode(rows.getString("open_ports")),
                        firstSeen,
                        EpochNanos.toInstant(rows.getLong("last_seen")),
                        rows.getInt("times_seen"),
                        rows.getBoolean("gateway"),
                        rows.getBoolean("online"),
                        firstSeen.isAfter(recentSince) && !rows.getBoolean("known")));
            }
        }
        return devices;
    }

    private static String either(String preferred, String otherwise) {
        return preferred != null ? preferred : otherwise;
    }

    private static Instant earlier(Instant one, Instant other) {
        return one.isBefore(other) ? one : other;
    }
}
