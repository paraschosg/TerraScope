package com.terrascope.data;

import com.terrascope.model.insights.NamedCount;
import com.terrascope.model.scan.Finding;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.Severity;

import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Scans as stored: the complete result as JSON, the columns the history lists, an index of
 * hosts and open ports for searching and counting, and the findings. Every query is limited to
 * one account. Stateless apart from the JSON codec.
 */
public final class ScanStore {

    /** Receives stored scans one at a time. */
    @FunctionalInterface
    public interface StoredResultReader {
        void read(long scanId, String resultJson) throws IOException;
    }

    private static final String RECORD_COLUMNS = """
            id, job_id, started_at, finished_at, targets, profile_name, engine, state, hosts_up, open_ports,
            findings""";

    private final RecordJson json;

    public ScanStore(RecordJson json) {
        this.json = json;
    }

    /** Stores the result; empty when this account already has a scan of that job. */
    public OptionalLong insert(Connection connection, long userId, ScanResult result) throws SQLException {
        ScanRequest request = result.request();
        Instant finishedAt = result.finishedAt() == null ? result.startedAt() : result.finishedAt();
        long scanId;
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO scans (user_id, job_id, started_at, finished_at, targets, targets_key, ports_key,
                                   scans_ports, profile_name, engine, state, hosts_up, open_ports, findings,
                                   result_json)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id, job_id) DO NOTHING""", Statement.RETURN_GENERATED_KEYS)) {
            insert.setLong(1, userId);
            insert.setString(2, result.jobId());
            insert.setLong(3, EpochNanos.of(result.startedAt()));
            insert.setLong(4, EpochNanos.of(finishedAt));
            insert.setString(5, request.targets());
            insert.setString(6, SpecKey.ofTargets(request));
            insert.setString(7, SpecKey.ofPorts(request));
            insert.setBoolean(8, request.scanPorts());
            insert.setString(9, profileName(request.profileId()));
            insert.setString(10, request.engine().name());
            insert.setString(11, result.state().name());
            insert.setInt(12, result.hostsUp());
            insert.setInt(13, result.openPorts());
            insert.setInt(14, result.findings().size());
            insert.setString(15, json.write(result));
            if (insert.executeUpdate() == 0) {
                return OptionalLong.empty();
            }
            try (ResultSet keys = insert.getGeneratedKeys()) {
                keys.next();
                scanId = keys.getLong(1);
            }
        }
        indexHosts(connection, userId, scanId, result.hosts());
        storeFindings(connection, userId, scanId, result.findings());
        return OptionalLong.of(scanId);
    }

    /** How many scans the account has. */
    public long count(Connection connection, long userId) throws SQLException {
        return Rows.countOf(connection, "scans", userId);
    }

    /**
     * Newest first.
     *
     * @param query matches targets, host addresses, host names and service names; blank = all
     */
    public List<ScanRecord> list(Connection connection, long userId, String query, int limit, int offset)
            throws SQLException {
        if (limit <= 0) {
            return List.of();
        }
        boolean all = SearchPattern.matchesAll(query);
        String sql = "SELECT " + RECORD_COLUMNS + " FROM scans s WHERE s.user_id = ?"
                + (all ? "" : """
                 AND (s.targets LIKE ? ESCAPE '\\'
                      OR EXISTS (SELECT 1 FROM scan_hosts h
                                 WHERE h.scan_id = s.id AND h.user_id = s.user_id
                                   AND (h.address LIKE ? ESCAPE '\\' OR h.hostnames LIKE ? ESCAPE '\\'))
                      OR EXISTS (SELECT 1 FROM scan_open_ports p
                                 WHERE p.scan_id = s.id AND p.user_id = s.user_id
                                   AND p.service LIKE ? ESCAPE '\\'))""")
                + " ORDER BY s.started_at DESC, s.id DESC LIMIT ? OFFSET ?";
        try (PreparedStatement select = connection.prepareStatement(sql)) {
            int index = 1;
            select.setLong(index++, userId);
            if (!all) {
                String pattern = SearchPattern.containing(query);
                for (int i = 0; i < 4; i++) {
                    select.setString(index++, pattern);
                }
            }
            select.setInt(index++, limit);
            select.setInt(index, Math.max(0, offset));
            return records(select);
        }
    }

    public Optional<ScanRecord> record(Connection connection, long userId, long scanId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT " + RECORD_COLUMNS + " FROM scans WHERE user_id = ? AND id = ?")) {
            select.setLong(1, userId);
            select.setLong(2, scanId);
            return records(select).stream().findFirst();
        }
    }

    public Optional<ScanRecord> recordOfJob(Connection connection, long userId, String jobId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT " + RECORD_COLUMNS + " FROM scans WHERE user_id = ? AND job_id = ?")) {
            select.setLong(1, userId);
            select.setString(2, jobId);
            return records(select).stream().findFirst();
        }
    }

    /** Empty when the scan is unknown to this account or its stored result cannot be read. */
    public Optional<ScanResult> result(Connection connection, long userId, long scanId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT result_json FROM scans WHERE user_id = ? AND id = ?")) {
            select.setLong(1, userId);
            select.setLong(2, scanId);
            try (ResultSet row = select.executeQuery()) {
                return row.next() ? json.read(row.getString(1), ScanResult.class) : Optional.empty();
            }
        }
    }

    /** Hands every stored scan of the account to {@code reader}, oldest first, as the JSON it is kept as. */
    public void readAll(Connection connection, long userId, StoredResultReader reader)
            throws SQLException, IOException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT id, result_json FROM scans WHERE user_id = ? ORDER BY started_at, id")) {
            select.setLong(1, userId);
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    reader.read(rows.getLong(1), rows.getString(2));
                }
            }
        }
    }

    /**
     * The most recent scan that started before {@code scanId}, finished COMPLETED and has the
     * same engine, the same answer to "scan ports?" and the same targets and ports
     * specifications (see {@link SpecKey}).
     */
    public Optional<ScanRecord> previousOf(Connection connection, long userId, long scanId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT p.id, p.job_id, p.started_at, p.finished_at, p.targets, p.profile_name, p.engine,
                       p.state, p.hosts_up, p.open_ports, p.findings
                FROM scans s
                JOIN scans p ON p.user_id = s.user_id
                            AND p.engine = s.engine
                            AND p.scans_ports = s.scans_ports
                            AND p.targets_key = s.targets_key
                            AND p.ports_key = s.ports_key
                WHERE s.user_id = ? AND s.id = ?
                  AND p.state = ?
                  AND (p.started_at < s.started_at OR (p.started_at = s.started_at AND p.id < s.id))
                ORDER BY p.started_at DESC, p.id DESC
                LIMIT 1""")) {
            select.setLong(1, userId);
            select.setLong(2, scanId);
            select.setString(3, ScanState.COMPLETED.name());
            return records(select).stream().findFirst();
        }
    }

    /** Removes the scan with its index and findings. Sightings of devices lose their scan id. */
    public boolean delete(Connection connection, long userId, long scanId) throws SQLException {
        try (PreparedStatement delete = connection.prepareStatement(
                "DELETE FROM scans WHERE user_id = ? AND id = ?")) {
            delete.setLong(1, userId);
            delete.setLong(2, scanId);
            return delete.executeUpdate() > 0;
        }
    }

    public void deleteAll(Connection connection, long userId) throws SQLException {
        try (PreparedStatement delete = connection.prepareStatement("DELETE FROM scans WHERE user_id = ?")) {
            delete.setLong(1, userId);
            delete.executeUpdate();
        }
    }

    /** When the scans that started at or after {@code since} started, oldest first. */
    public List<Instant> startTimes(Connection connection, long userId, Instant since) throws SQLException {
        List<Instant> times = new ArrayList<>();
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT started_at FROM scans WHERE user_id = ? AND started_at >= ? ORDER BY started_at")) {
            select.setLong(1, userId);
            select.setLong(2, EpochNanos.of(since));
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    times.add(EpochNanos.toInstant(rows.getLong(1)));
                }
            }
        }
        return times;
    }

    /**
     * Service names by the number of devices that offered them in scans started at or after
     * {@code since}, most devices first. Ports without a detected service do not count.
     */
    public List<NamedCount> topServices(Connection connection, long userId, Instant since, int limit)
            throws SQLException {
        return counts(connection, userId, since, limit, """
                SELECT p.service, COUNT(DISTINCT p.device_key) AS devices
                FROM scan_open_ports p JOIN scans s ON s.id = p.scan_id
                WHERE p.user_id = ? AND s.user_id = p.user_id AND s.started_at >= ?
                  AND p.service <> '' AND p.service <> 'unknown'
                GROUP BY p.service
                ORDER BY devices DESC, p.service
                LIMIT ?""");
    }

    /** Open ports, named like "443/tcp", by the number of devices that had them open. */
    public List<NamedCount> topPorts(Connection connection, long userId, Instant since, int limit)
            throws SQLException {
        return counts(connection, userId, since, limit, """
                SELECT p.port || '/' || p.protocol, COUNT(DISTINCT p.device_key) AS devices
                FROM scan_open_ports p JOIN scans s ON s.id = p.scan_id
                WHERE p.user_id = ? AND s.user_id = p.user_id AND s.started_at >= ?
                GROUP BY p.port, p.protocol
                ORDER BY devices DESC, p.port, p.protocol
                LIMIT ?""");
    }

    /**
     * The distinct findings (code, host, port) of scans started at or after {@code since}, each as
     * it was last reported; most severe first, then most recently reported first.
     */
    public List<Finding> findings(Connection connection, long userId, Instant since) throws SQLException {
        record Key(String code, String host, Integer port) {
        }
        record Reported(Finding finding, long order) {
        }
        Map<Key, Reported> latest = new LinkedHashMap<>();
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT f.severity, f.code, f.title, f.detail, f.host_address, f.port, f.advice
                FROM findings f JOIN scans s ON s.id = f.scan_id
                WHERE f.user_id = ? AND s.user_id = f.user_id AND s.started_at >= ?
                ORDER BY s.started_at DESC, s.id DESC, f.id""")) {
            select.setLong(1, userId);
            select.setLong(2, EpochNanos.of(since));
            try (ResultSet rows = select.executeQuery()) {
                long order = 0;
                while (rows.next()) {
                    Finding finding = new Finding(
                            severity(rows.getString("severity")),
                            rows.getString("code"),
                            rows.getString("title"),
                            rows.getString("detail"),
                            rows.getString("host_address"),
                            Rows.intOrNull(rows, "port"),
                            rows.getString("advice"));
                    Key key = new Key(finding.code(), finding.hostAddress(), finding.port());
                    latest.putIfAbsent(key, new Reported(finding, order++));
                }
            }
        }
        return latest.values().stream()
                .sorted(Comparator.comparing((Reported reported) -> reported.finding().severity()).reversed()
                        .thenComparingLong(Reported::order))
                .map(Reported::finding)
                .toList();
    }

    private void indexHosts(Connection connection, long userId, long scanId, List<Host> hosts)
            throws SQLException {
        try (PreparedStatement host = connection.prepareStatement(
                "INSERT INTO scan_hosts (scan_id, user_id, address, hostnames, up) VALUES (?, ?, ?, ?, ?)");
             PreparedStatement port = connection.prepareStatement("""
                     INSERT INTO scan_open_ports (scan_id, user_id, address, device_key, port, protocol, service)
                     VALUES (?, ?, ?, ?, ?, ?, ?)""")) {
            for (Host found : hosts) {
                String address = Addresses.normalise(found.address());
                if (address == null || address.isEmpty()) {
                    continue;
                }
                boolean up = found.status() == Host.Status.UP;
                host.setLong(1, scanId);
                host.setLong(2, userId);
                host.setString(3, address);
                host.setString(4, String.join(" ", found.hostnames()));
                host.setBoolean(5, up);
                host.addBatch();
                if (!up) {
                    continue;
                }
                String mac = MacAddress.normalise(found.mac());
                for (PortResult open : found.ports()) {
                    if (open.state() != PortState.OPEN) {
                        continue;
                    }
                    port.setLong(1, scanId);
                    port.setLong(2, userId);
                    port.setString(3, address);
                    port.setString(4, mac == null ? address : mac);
                    port.setInt(5, open.port());
                    port.setString(6, open.protocol().label());
                    port.setString(7, serviceName(open));
                    port.addBatch();
                }
            }
            host.executeBatch();
            port.executeBatch();
        }
    }

    private static void storeFindings(Connection connection, long userId, long scanId, List<Finding> findings)
            throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO findings (scan_id, user_id, severity, code, title, detail, host_address, port, advice)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""")) {
            for (Finding finding : findings) {
                insert.setLong(1, scanId);
                insert.setLong(2, userId);
                insert.setString(3, (finding.severity() == null ? Severity.INFO : finding.severity()).name());
                insert.setString(4, text(finding.code()));
                insert.setString(5, text(finding.title()));
                insert.setString(6, text(finding.detail()));
                insert.setString(7, text(Addresses.normalise(finding.hostAddress())));
                insert.setObject(8, finding.port());
                insert.setString(9, text(finding.advice()));
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }

    private static List<NamedCount> counts(Connection connection, long userId, Instant since, int limit,
                                           String sql) throws SQLException {
        List<NamedCount> counts = new ArrayList<>();
        try (PreparedStatement select = connection.prepareStatement(sql)) {
            select.setLong(1, userId);
            select.setLong(2, EpochNanos.of(since));
            select.setInt(3, limit);
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    counts.add(new NamedCount(rows.getString(1), rows.getLong(2)));
                }
            }
        }
        return counts;
    }

    private static List<ScanRecord> records(PreparedStatement select) throws SQLException {
        List<ScanRecord> records = new ArrayList<>();
        try (ResultSet rows = select.executeQuery()) {
            while (rows.next()) {
                Instant startedAt = EpochNanos.toInstant(rows.getLong("started_at"));
                Instant finishedAt = EpochNanos.toInstant(rows.getLong("finished_at"));
                records.add(new ScanRecord(
                        rows.getLong("id"),
                        rows.getString("job_id"),
                        startedAt,
                        Duration.between(startedAt, finishedAt),
                        rows.getString("targets"),
                        rows.getString("profile_name"),
                        ScanEngineKind.valueOf(rows.getString("engine")),
                        ScanState.valueOf(rows.getString("state")),
                        rows.getInt("hosts_up"),
                        rows.getInt("open_ports"),
                        rows.getInt("findings")));
            }
        }
        return records;
    }

    private static String profileName(String profileId) {
        return ScanProfile.builtIn().stream()
                .filter(profile -> profile.id().equals(profileId))
                .map(ScanProfile::name)
                .findFirst()
                .orElse(profileId == null || profileId.isBlank() ? ScanProfile.byId(ScanProfile.CUSTOM).name()
                        : profileId);
    }

    private static String serviceName(PortResult port) {
        if (port.service() == null || port.service().name() == null) {
            return "";
        }
        return port.service().name().strip().toLowerCase(Locale.ROOT);
    }

    private static Severity severity(String name) {
        try {
            return Severity.valueOf(name);
        } catch (IllegalArgumentException unknown) {
            return Severity.INFO;
        }
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }
}
