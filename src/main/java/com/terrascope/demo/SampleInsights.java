package com.terrascope.demo;

import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.model.capture.Talker;
import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.insights.DailyActivity;
import com.terrascope.model.insights.InsightsSummary;
import com.terrascope.model.insights.NamedCount;
import com.terrascope.model.insights.Period;
import com.terrascope.model.insights.ProtocolShare;
import com.terrascope.model.insights.ToolUsage;
import com.terrascope.model.insights.Totals;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.scan.Finding;
import com.terrascope.model.scan.PortResult;
import com.terrascope.service.InsightsService;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The dashboard numbers of the signed-in sample account, computed from its records exactly as
 * {@link Totals} and {@link InsightsSummary} define them. Days are counted in the system time zone.
 * Thread-safe; nothing blocks.
 */
final class SampleInsights implements InsightsService {

    private static final int TOP = 10;

    private final SampleAccounts accounts;
    private final SampleTime time;
    private final ZoneId zone;

    SampleInsights(SampleAccounts accounts, SampleTime time, ZoneId zone) {
        this.accounts = accounts;
        this.time = time;
        this.zone = zone;
    }

    @Override
    public InsightsSummary summary(Period period) {
        AccountRecords records = accounts.currentRecords().orElse(null);
        if (records == null) {
            return InsightsSummary.empty(period);
        }
        Instant now = time.now();
        Instant start = period.length() == null ? Instant.MIN : now.minus(period.length());

        List<AccountRecords.StoredScan> scans = records.scans().stream()
                .filter(scan -> !scan.result().startedAt().isBefore(start)).toList();
        List<AccountRecords.StoredDevice> seen = records.devices().stream()
                .filter(device -> device.sightings().stream().anyMatch(s -> !s.at().isBefore(start))).toList();
        List<AccountRecords.StoredDevice> fresh = seen.stream()
                .filter(device -> !device.firstSeen().isBefore(start)).toList();
        List<CaptureSummary> captures = records.captures().stream().map(CaptureRecord::summary)
                .filter(summary -> !summary.startedAt().isBefore(start)).toList();
        List<AccountRecords.TerminalUse> terminals = records.terminals().stream()
                .filter(use -> !use.openedAt().isBefore(start)).toList();

        List<com.terrascope.model.wifi.WifiSurvey> wifi = records.wifiSurveys().stream()
                .filter(survey -> !survey.takenAt().isBefore(start)).toList();
        long openPorts = seen.stream().mapToLong(device -> device.openPorts().size()).sum();
        long newlyOpen = 0;
        for (AccountRecords.StoredDevice device : records.devices()) {
            if (device.firstSeen().isBefore(start)) {
                newlyOpen += device.firstOpen().values().stream().filter(at -> !at.isBefore(start)).count();
            }
        }
        Map<String, Finding> findings = new LinkedHashMap<>();
        scans.stream()
                .sorted(Comparator.comparing(scan -> scan.result().startedAt()))
                .forEach(scan -> scan.result().findings().forEach(finding -> findings.put(
                        finding.code() + "|" + finding.hostAddress() + "|" + finding.port(), finding)));
        Totals totals = new Totals(scans.size(), seen.size(), fresh.size(), openPorts, newlyOpen, findings.size(),
                captures.size(), captures.stream().mapToLong(CaptureSummary::packets).sum(),
                captures.stream().mapToLong(CaptureSummary::bytes).sum(), terminals.size(),
                terminals.stream().mapToLong(AccountRecords.TerminalUse::commands).sum(),
                wifi.size(), wifi.stream().flatMap(survey -> survey.networks().stream())
                        .map(com.terrascope.model.wifi.WifiNetwork::id).distinct().count());

        return new InsightsSummary(period, totals,
                days(period, now, records, scans, captures, terminals),
                protocolMix(captures),
                talkers(captures),
                services(seen),
                ports(seen),
                fresh.stream().map(device -> device.toDevice(now))
                        .sorted(Comparator.comparing(Device::firstSeen).reversed()).toList(),
                findings.values().stream().sorted(FindingRules.mostSevereFirst()).limit(TOP).toList(),
                usage(records, start));
    }

    @Override
    public List<ActivityEntry> recentActivity(int limit) {
        return accounts.currentRecords().map(AccountRecords::activity).orElse(List.of()).stream()
                .sorted(Comparator.comparing(ActivityEntry::at).thenComparingLong(ActivityEntry::id).reversed())
                .limit(Math.max(0, limit))
                .toList();
    }

    private List<DailyActivity> days(Period period, Instant now, AccountRecords records,
                                     List<AccountRecords.StoredScan> scans, List<CaptureSummary> captures,
                                     List<AccountRecords.TerminalUse> terminals) {
        LocalDate today = LocalDate.ofInstant(now, zone);
        LocalDate first;
        if (period.length() == null) {
            first = today;
            for (AccountRecords.StoredScan scan : scans) {
                first = min(first, day(scan.result().startedAt()));
            }
            for (CaptureSummary capture : captures) {
                first = min(first, day(capture.startedAt()));
            }
            for (AccountRecords.TerminalUse use : terminals) {
                first = min(first, day(use.openedAt()));
            }
            for (ActivityEntry entry : records.activity()) {
                first = min(first, day(entry.at()));
            }
        } else {
            first = today.minusDays(period.length().toDays() - 1);
        }
        Map<LocalDate, int[]> counts = new HashMap<>();
        scans.forEach(scan -> counts.computeIfAbsent(day(scan.result().startedAt()), d -> new int[3])[0]++);
        captures.forEach(capture -> counts.computeIfAbsent(day(capture.startedAt()), d -> new int[3])[1]++);
        terminals.forEach(use -> counts.computeIfAbsent(day(use.openedAt()), d -> new int[3])[2]++);
        List<DailyActivity> days = new ArrayList<>();
        for (LocalDate day = first; !day.isAfter(today); day = day.plusDays(1)) {
            int[] count = counts.getOrDefault(day, new int[3]);
            days.add(new DailyActivity(day, count[0], count[1], count[2]));
        }
        return days;
    }

    private static List<ProtocolShare> protocolMix(List<CaptureSummary> captures) {
        Map<ProtocolFamily, long[]> families = new EnumMap<>(ProtocolFamily.class);
        for (CaptureSummary capture : captures) {
            for (Map.Entry<ProtocolKind, Long> entry : capture.packetsByProtocol().entrySet()) {
                long[] sum = families.computeIfAbsent(entry.getKey().family(), f -> new long[2]);
                sum[0] += entry.getValue();
                sum[1] += capture.bytesByProtocol().getOrDefault(entry.getKey(), 0L);
            }
        }
        return families.entrySet().stream()
                .filter(entry -> entry.getValue()[0] > 0)
                .map(entry -> new ProtocolShare(entry.getKey(), entry.getValue()[0], entry.getValue()[1]))
                .sorted(Comparator.comparingLong(ProtocolShare::packets).reversed())
                .toList();
    }

    private static List<NamedCount> talkers(List<CaptureSummary> captures) {
        Map<String, Long> bytes = new HashMap<>();
        for (CaptureSummary capture : captures) {
            for (Talker talker : capture.topTalkers()) {
                bytes.merge(talker.address(), talker.bytes(), Long::sum);
            }
        }
        return top(bytes);
    }

    private static List<NamedCount> services(List<AccountRecords.StoredDevice> devices) {
        Map<String, Long> counts = new HashMap<>();
        for (AccountRecords.StoredDevice device : devices) {
            Set<String> names = new HashSet<>();
            for (PortResult port : device.services()) {
                if (port.service() != null && !port.service().name().equals("unknown")) {
                    names.add(port.service().name());
                }
            }
            names.forEach(name -> counts.merge(name, 1L, Long::sum));
        }
        return top(counts);
    }

    private static List<NamedCount> ports(List<AccountRecords.StoredDevice> devices) {
        Map<String, Long> counts = new HashMap<>();
        for (AccountRecords.StoredDevice device : devices) {
            for (int port : device.openPorts()) {
                counts.merge(port + "/tcp", 1L, Long::sum);
            }
        }
        return top(counts);
    }

    private static List<ToolUsage> usage(AccountRecords records, Instant start) {
        Map<String, Duration> time = new LinkedHashMap<>();
        Map<String, Integer> opened = new HashMap<>();
        for (AccountRecords.Visit visit : records.visits()) {
            if (visit.from().isBefore(start)) {
                continue;
            }
            time.merge(visit.viewId(), visit.length(), Duration::plus);
            opened.merge(visit.viewId(), 1, Integer::sum);
        }
        return time.entrySet().stream()
                .map(entry -> new ToolUsage(entry.getKey(), entry.getValue(), opened.get(entry.getKey())))
                .sorted(Comparator.comparing(ToolUsage::totalTime).reversed())
                .toList();
    }

    private static List<NamedCount> top(Map<String, Long> counts) {
        return counts.entrySet().stream()
                .map(entry -> new NamedCount(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparingLong(NamedCount::count).reversed().thenComparing(NamedCount::name))
                .limit(TOP)
                .toList();
    }

    private LocalDate day(Instant at) {
        return LocalDate.ofInstant(at, zone);
    }

    private static LocalDate min(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }
}
