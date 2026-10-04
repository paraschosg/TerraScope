package com.terrascope.demo;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.RecordsChanged;
import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.PortChange;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.ScanDiff;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.service.HistoryService;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;

/**
 * Past scans and captures of the signed-in sample account. Everything is empty while nobody is
 * signed in. Thread-safe; nothing blocks.
 */
final class SampleHistory implements HistoryService {

    private final SampleAccounts accounts;
    private final EventBus events;

    SampleHistory(SampleAccounts accounts, EventBus events) {
        this.accounts = accounts;
        this.events = events;
    }

    @Override
    public List<ScanRecord> scans(String query, int limit, int offset) {
        String wanted = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        return scansNewestFirst().stream()
                .filter(scan -> wanted.isEmpty() || matches(scan.result(), wanted))
                .skip(Math.max(0, offset))
                .limit(Math.max(0, limit))
                .map(AccountRecords.StoredScan::toRecord)
                .toList();
    }

    @Override
    public Optional<ScanResult> scan(long scanId) {
        return accounts.currentRecords().flatMap(records -> records.scan(scanId)).map(AccountRecords.StoredScan::result);
    }

    @Override
    public Optional<ScanRecord> scanByJobId(String jobId) {
        return accounts.currentRecords().flatMap(records -> records.scanByJobId(jobId))
                .map(AccountRecords.StoredScan::toRecord);
    }

    @Override
    public Optional<ScanRecord> previousOf(long scanId) {
        Optional<AccountRecords> records = accounts.currentRecords();
        Optional<AccountRecords.StoredScan> newer = records.flatMap(r -> r.scan(scanId));
        if (newer.isEmpty()) {
            return Optional.empty();
        }
        ScanRequest request = newer.get().result().request();
        return scansNewestFirst().stream()
                .filter(scan -> scan.result().startedAt().isBefore(newer.get().result().startedAt()))
                .filter(scan -> scan.result().state() == ScanState.COMPLETED)
                .filter(scan -> sameShape(scan.result().request(), request))
                .findFirst()
                .map(AccountRecords.StoredScan::toRecord);
    }

    @Override
    public Optional<ScanDiff> diff(long olderScanId, long newerScanId) {
        Optional<AccountRecords> records = accounts.currentRecords();
        Optional<ScanResult> older = records.flatMap(r -> r.scan(olderScanId)).map(AccountRecords.StoredScan::result);
        Optional<ScanResult> newer = records.flatMap(r -> r.scan(newerScanId)).map(AccountRecords.StoredScan::result);
        if (older.isEmpty() || newer.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(diff(olderScanId, older.get(), newerScanId, newer.get()));
    }

    static ScanDiff diff(long olderId, ScanResult older, long newerId, ScanResult newer) {
        Map<String, Host> before = up(older);
        Map<String, Host> after = up(newer);
        List<Host> newHosts = after.values().stream().filter(host -> !before.containsKey(host.address())).toList();
        List<Host> goneHosts = before.values().stream().filter(host -> !after.containsKey(host.address())).toList();
        List<PortChange> changes = new ArrayList<>();
        boolean samePorts = older.request().scanPorts() && newer.request().scanPorts()
                && ScanTargets.normalized(older.request().ports()).equals(ScanTargets.normalized(newer.request().ports()));
        if (samePorts) {
            for (Host host : after.values()) {
                Host earlier = before.get(host.address());
                if (earlier != null && earlier.probedPortCount() > 0 && host.probedPortCount() > 0) {
                    portChanges(earlier, host, changes);
                }
            }
        }
        return new ScanDiff(olderId, newerId, newHosts, goneHosts, changes);
    }

    @Override
    public void deleteScan(long scanId) {
        if (accounts.currentRecords().map(records -> records.deleteScan(scanId)).orElse(false)) {
            events.publish(new RecordsChanged(RecordKind.SCANS));
        }
    }

    @Override
    public List<CaptureRecord> captures(int limit, int offset) {
        List<CaptureRecord> all = new ArrayList<>(accounts.currentRecords().map(AccountRecords::captures).orElse(List.of()));
        all.sort(Comparator.comparing((CaptureRecord record) -> record.summary().startedAt()).reversed());
        return all.stream().skip(Math.max(0, offset)).limit(Math.max(0, limit)).toList();
    }

    @Override
    public Optional<CaptureRecord> capture(long captureId) {
        return accounts.currentRecords().flatMap(records -> records.captures().stream()
                .filter(record -> record.id() == captureId).findFirst());
    }

    @Override
    public void deleteCapture(long captureId) {
        if (accounts.currentRecords().map(records -> records.deleteCapture(captureId)).orElse(false)) {
            events.publish(new RecordsChanged(RecordKind.CAPTURES));
        }
    }

    @Override
    public long countScans() {
        return accounts.currentRecords().map(records -> (long) records.scans().size()).orElse(0L);
    }

    @Override
    public long countCaptures() {
        return accounts.currentRecords().map(records -> (long) records.captures().size()).orElse(0L);
    }

    @Override
    public long countWifiSurveys() {
        return accounts.currentRecords().map(records -> (long) records.wifiSurveys().size()).orElse(0L);
    }

    // Internals --------------------------------------------------------------------------------

    private List<AccountRecords.StoredScan> scansNewestFirst() {
        List<AccountRecords.StoredScan> all = new ArrayList<>(
                accounts.currentRecords().map(AccountRecords::scans).orElse(List.of()));
        all.sort(Comparator.comparing((AccountRecords.StoredScan scan) -> scan.result().startedAt())
                .thenComparingLong(AccountRecords.StoredScan::id).reversed());
        return all;
    }

    private static boolean matches(ScanResult result, String wanted) {
        if (result.request().targets().toLowerCase(Locale.ROOT).contains(wanted)) {
            return true;
        }
        for (Host host : result.hosts()) {
            if (host.address().toLowerCase(Locale.ROOT).contains(wanted)) {
                return true;
            }
            for (String name : host.hostnames()) {
                if (name.toLowerCase(Locale.ROOT).contains(wanted)) {
                    return true;
                }
            }
            for (PortResult port : host.ports()) {
                if (port.service() != null && (port.service().name().toLowerCase(Locale.ROOT).contains(wanted)
                        || port.service().describe().toLowerCase(Locale.ROOT).contains(wanted))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean sameShape(ScanRequest a, ScanRequest b) {
        return a.engine() == b.engine() && a.scanPorts() == b.scanPorts()
                && ScanTargets.normalized(a.targets()).equals(ScanTargets.normalized(b.targets()))
                && ScanTargets.normalized(a.ports()).equals(ScanTargets.normalized(b.ports()));
    }

    private static Map<String, Host> up(ScanResult result) {
        Map<String, Host> hosts = new LinkedHashMap<>();
        for (Host host : result.hosts()) {
            if (host.status() == Host.Status.UP) {
                hosts.put(host.address(), host);
            }
        }
        return hosts;
    }

    private static void portChanges(Host earlier, Host later, List<PortChange> changes) {
        Map<String, PortResult> before = new LinkedHashMap<>();
        for (PortResult port : earlier.ports()) {
            before.put(port.label(), port);
        }
        Map<String, PortResult> after = new LinkedHashMap<>();
        for (PortResult port : later.ports()) {
            after.put(port.label(), port);
        }
        TreeSet<String> labels = new TreeSet<>(Comparator.comparingInt((String label) ->
                Integer.parseInt(label.substring(0, label.indexOf('/')))).thenComparing(label -> label));
        labels.addAll(before.keySet());
        labels.addAll(after.keySet());
        for (String label : labels) {
            PortResult old = before.get(label);
            PortResult now = after.get(label);
            String serviceBefore = old == null || old.service() == null ? null : old.service().describe();
            String serviceAfter = now == null || now.service() == null ? null : now.service().describe();
            boolean stateChanged = (old == null ? null : old.state()) != (now == null ? null : now.state());
            boolean serviceChanged = serviceBefore != null && serviceAfter != null
                    && !Objects.equals(serviceBefore, serviceAfter);
            if (stateChanged || serviceChanged) {
                PortResult any = now != null ? now : old;
                changes.add(new PortChange(later.address(), any.port(), any.protocol(),
                        old == null ? null : old.state(), now == null ? null : now.state(), serviceBefore, serviceAfter));
            }
        }
    }
}
