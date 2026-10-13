package com.terrascope.processes;

import com.terrascope.model.process.NetConnection;
import com.terrascope.model.process.PerformanceSample;
import com.terrascope.model.process.ProcessFinding;
import com.terrascope.model.process.ProcessFinding.Kind;
import com.terrascope.model.process.ProcessFinding.Level;
import com.terrascope.model.process.ProcessInfo;
import com.terrascope.model.system.SystemUnits;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Notices what stands out, from a few minutes of snapshots: sustained processor load, memory and
 * commit pressure, memory that keeps growing, handle leaks, programs running from temporary or
 * download folders, programs that accept connections from other computers, busy disks, heavy I/O
 * and many copies of one program. Load rules need {@link #SUSTAINED} of history so a short burst
 * never raises a finding. Not thread-safe: one sampler thread feeds it.
 */
final class Analyzer {

    /** How long load must last before it is reported. */
    static final Duration SUSTAINED = Duration.ofSeconds(15);
    /** How long memory growth must be watched before it is reported. */
    static final Duration GROWTH_WINDOW = Duration.ofMinutes(2);
    /** How much history is kept. */
    static final Duration HISTORY = Duration.ofMinutes(5);

    static final double SATURATED = 0.90;
    static final double PROCESS_SHARE = 0.25;
    static final double ONE_CORE = 0.90;
    static final double MEMORY_PRESSURE = 0.85;
    static final double COMMIT_HIGH = 0.90;
    static final long GROWTH_BYTES = 100L * 1024 * 1024;
    static final double GROWTH_SHARE = 0.20;
    static final int HANDLES = 10_000;
    static final long HEAVY_IO = 50L * 1024 * 1024;
    static final int MANY_INSTANCES = 40;
    private static final Set<String> COMMON_MANY = Set.of("svchost.exe", "conhost.exe", "runtimebroker.exe");
    /** Windows' own service hosts, whose path a standard user cannot read. */
    private static final Set<String> WINDOWS_HOSTS = Set.of("svchost.exe", "lsass.exe", "wininit.exe", "services.exe",
            "spoolsv.exe", "system", "lsaiso.exe", "searchindexer.exe");
    private static final List<String> UNUSUAL_FOLDERS = List.of("\\appdata\\local\\temp\\", "\\windows\\temp\\",
            "\\downloads\\", "\\$recycle.bin\\", "\\users\\public\\");

    private record Point(Instant at, double cpu, long committed, long io) {
    }

    private record SystemPoint(Instant at, double cpu, double diskActive) {
    }

    private final String windowsFolder;
    private final Deque<SystemPoint> system = new ArrayDeque<>();
    private final Map<String, Deque<Point>> byProcess = new HashMap<>();

    Analyzer(String windowsFolder) {
        this.windowsFolder = (windowsFolder == null || windowsFolder.isBlank() ? "c:\\windows" : windowsFolder)
                .toLowerCase(Locale.ROOT).replaceAll("\\\\+$", "") + "\\";
    }

    /** Adds the snapshot to the history and returns what holds now, warnings first. */
    List<ProcessFinding> update(PerformanceSample performance, List<ProcessInfo> processes, List<NetConnection> sockets) {
        Instant now = performance.at();
        system.addLast(new SystemPoint(now, performance.cpu(), performance.diskActive()));
        trim(system, now, SystemPoint::at);
        Set<String> alive = new HashSet<>();
        for (ProcessInfo p : processes) {
            alive.add(p.key());
            Deque<Point> points = byProcess.computeIfAbsent(p.key(), k -> new ArrayDeque<>());
            points.addLast(new Point(now, p.cpu(), p.committedBytes(), p.ioPerSecond()));
            trim(points, now, Point::at);
        }
        byProcess.keySet().retainAll(alive);

        int logical = Math.max(1, performance.cores().size());
        List<ProcessFinding> findings = new ArrayList<>();
        cpuSaturated(findings, processes);
        memory(findings, performance, processes);
        for (ProcessInfo p : processes) {
            Deque<Point> points = byProcess.get(p.key());
            if (p.pid() > 4 && !p.self()) {
                highCpu(findings, p, points, logical);
                growth(findings, p, points);
                heavyIo(findings, p, points);
            }
            if (p.pid() > 4 && p.handles() >= HANDLES) {
                findings.add(new ProcessFinding(Kind.HANDLE_LEAK, Level.INFO, p.pid(), p.displayName(),
                        p.displayName() + " holds " + count(p.handles()) + " handles",
                        "Most programs hold a few hundred to a few thousand. A number that keeps rising points to a handle leak.",
                        "If it keeps rising and Windows gets slower, restart " + p.displayName() + "."));
            }
            unusualLocation(findings, p);
        }
        listening(findings, processes, sockets);
        diskBusy(findings, processes);
        manyInstances(findings, processes);
        findings.sort(Comparator.comparing((ProcessFinding f) -> f.level() == Level.WARNING ? 0 : 1)
                .thenComparing(ProcessFinding::kind).thenComparing(ProcessFinding::processName));
        return findings;
    }

    private void cpuSaturated(List<ProcessFinding> findings, List<ProcessInfo> processes) {
        if (!sustained(system, SystemPoint::at) || averageSystem(true) < SATURATED) {
            return;
        }
        findings.add(new ProcessFinding(Kind.CPU_SATURATED, Level.WARNING, 0, "",
                "The processor has been nearly full for " + SUSTAINED.toSeconds() + " seconds",
                "Busiest now: " + top(processes, Comparator.comparingDouble(ProcessInfo::cpu),
                        p -> SystemUnits.percent(p.cpu())) + ".",
                "Programs will feel slow. Wait for the busiest one to finish, or end it if it should not be working."));
    }

    private void highCpu(List<ProcessFinding> findings, ProcessInfo p, Deque<Point> points, int logical) {
        if (!sustained(points, Point::at)) {
            return;
        }
        double average = recent(points).stream().mapToDouble(Point::cpu).average().orElse(0);
        if (average >= PROCESS_SHARE) {
            findings.add(new ProcessFinding(Kind.HIGH_CPU, Level.WARNING, p.pid(), p.displayName(),
                    p.displayName() + " has used " + SystemUnits.percent(average) + " of the processor for "
                            + SUSTAINED.toSeconds() + " seconds",
                    "That is a large share for one program (" + p.name() + ", process " + p.pid() + ").",
                    "If you are not using it for something heavy (a game, a video, a build), close it or end it."));
        } else if (logical > 1 && average >= ONE_CORE / logical) {
            findings.add(new ProcessFinding(Kind.HIGH_CPU, Level.INFO, p.pid(), p.displayName(),
                    p.displayName() + " keeps one processor core fully busy",
                    "It has used about " + SystemUnits.percent(average) + " of the whole processor for "
                            + SUSTAINED.toSeconds() + " seconds, which is one of " + logical + " logical processors.",
                    "A program stuck in a loop looks like this. If it is not doing anything you asked for, end it."));
        }
    }

    private void memory(List<ProcessFinding> findings, PerformanceSample performance, List<ProcessInfo> processes) {
        if (performance.memoryFraction() >= MEMORY_PRESSURE) {
            findings.add(new ProcessFinding(Kind.MEMORY_PRESSURE, Level.WARNING, 0, "",
                    "Memory is " + SystemUnits.percent(performance.memoryFraction()) + " full",
                    SystemUnits.bytes(performance.memoryUsedBytes()) + " of " + SystemUnits.bytes(performance.memoryTotalBytes())
                            + " in use. Biggest: " + top(processes, Comparator.comparingLong(ProcessInfo::memoryBytes),
                            p -> SystemUnits.bytes(p.memoryBytes())) + ".",
                    "Windows starts moving memory to the disk and slows down. Close programs you do not need."));
        }
        if (performance.commitFraction() >= COMMIT_HIGH) {
            findings.add(new ProcessFinding(Kind.COMMIT_HIGH, Level.WARNING, 0, "",
                    "Windows has promised " + SystemUnits.percent(performance.commitFraction()) + " of the memory it can",
                    SystemUnits.bytes(performance.commitUsedBytes()) + " of " + SystemUnits.bytes(performance.commitLimitBytes())
                            + " committed. When it runs out, programs fail to start or crash.",
                    "Close programs you do not need, or let Windows manage the page file size."));
        }
    }

    private void growth(List<ProcessFinding> findings, ProcessInfo p, Deque<Point> points) {
        if (points.size() < 4 || Duration.between(points.getFirst().at(), points.getLast().at()).compareTo(GROWTH_WINDOW) < 0) {
            return;
        }
        // Ten buckets over the window; growth must be steady, not one jump.
        List<Point> all = new ArrayList<>(points);
        int buckets = 10;
        double[] means = new double[buckets];
        for (int b = 0; b < buckets; b++) {
            List<Point> slice = all.subList(b * all.size() / buckets, Math.max(b * all.size() / buckets + 1,
                    (b + 1) * all.size() / buckets));
            means[b] = slice.stream().mapToLong(Point::committed).average().orElse(0);
        }
        int rising = 0;
        for (int b = 1; b < buckets; b++) {
            if (means[b] > means[b - 1]) {
                rising++;
            }
        }
        long grown = (long) (means[buckets - 1] - means[0]);
        if (rising >= 7 && grown >= GROWTH_BYTES && means[0] > 0 && grown >= means[0] * GROWTH_SHARE) {
            Duration watched = Duration.between(all.getFirst().at(), all.getLast().at());
            findings.add(new ProcessFinding(Kind.MEMORY_GROWTH, Level.WARNING, p.pid(), p.displayName(),
                    p.displayName() + " keeps using more memory: +" + SystemUnits.bytes(grown) + " in "
                            + SystemUnits.duration(watched),
                    "Its private memory rose steadily from " + SystemUnits.bytes((long) means[0]) + " to "
                            + SystemUnits.bytes((long) means[buckets - 1]) + ".",
                    "This can be a memory leak. If it keeps growing, save your work and restart " + p.displayName() + "."));
        }
    }

    private void heavyIo(List<ProcessFinding> findings, ProcessInfo p, Deque<Point> points) {
        if (!sustained(points, Point::at)) {
            return;
        }
        double average = recent(points).stream().mapToLong(Point::io).average().orElse(0);
        if (average >= HEAVY_IO) {
            findings.add(new ProcessFinding(Kind.HEAVY_IO, Level.INFO, p.pid(), p.displayName(),
                    p.displayName() + " reads and writes " + SystemUnits.bytes((long) average) + "/s",
                    "That has lasted " + SystemUnits.duration(SUSTAINED) + " or more. Copying, installing, backing up or "
                            + "indexing look like this.",
                    "If you did not start anything like that, find out what it is doing before it fills the disk."));
        }
    }

    private void unusualLocation(List<ProcessFinding> findings, ProcessInfo p) {
        String path = p.path().toLowerCase(Locale.ROOT);
        for (String folder : UNUSUAL_FOLDERS) {
            if (path.contains(folder)) {
                findings.add(new ProcessFinding(Kind.UNUSUAL_LOCATION, Level.WARNING, p.pid(), p.displayName(),
                        p.displayName() + " runs from a " + folderWord(folder) + " folder",
                        p.path(),
                        "Installed programs run from Program Files. Installers and updaters may run from here for a "
                                + "moment; anything that stays could be unwanted. Check its signature in the details."));
                return;
            }
        }
    }

    private void listening(List<ProcessFinding> findings, List<ProcessInfo> processes, List<NetConnection> sockets) {
        Map<Long, TreeSet<Integer>> ports = new HashMap<>();
        for (NetConnection s : sockets) {
            if (s.protocol().equals("TCP") && s.listening() && s.everyNetwork()) {
                ports.computeIfAbsent(s.pid(), pid -> new TreeSet<>()).add(s.localPort());
            }
        }
        for (ProcessInfo p : processes) {
            TreeSet<Integer> open = ports.get(p.pid());
            String path = p.path().toLowerCase(Locale.ROOT);
            boolean windows = path.isEmpty() ? WINDOWS_HOSTS.contains(p.name().toLowerCase(Locale.ROOT))
                    : path.startsWith(windowsFolder);
            if (open == null || p.pid() <= 4 || windows) {
                continue;
            }
            String list = open.stream().limit(6).map(String::valueOf).collect(Collectors.joining(", "))
                    + (open.size() > 6 ? " and " + (open.size() - 6) + " more" : "");
            findings.add(new ProcessFinding(Kind.LISTENING, Level.INFO, p.pid(), p.displayName(),
                    p.displayName() + " accepts connections from other computers",
                    "Listening on every network on TCP " + (open.size() == 1 ? "port " : "ports ") + list + ".",
                    "Fine for a server, a game or a sharing tool you use. If not, close it, or let Windows Firewall "
                            + "block it on public networks."));
        }
    }

    private void diskBusy(List<ProcessFinding> findings, List<ProcessInfo> processes) {
        if (!sustained(system, SystemPoint::at) || averageSystem(false) < SATURATED) {
            return;
        }
        findings.add(new ProcessFinding(Kind.DISK_BUSY, Level.WARNING, 0, "",
                "The disks have been busy " + SystemUnits.percent(averageSystem(false)) + " of the time",
                "Most reading and writing: " + top(processes, Comparator.comparingLong(ProcessInfo::ioPerSecond),
                        p -> SystemUnits.bytes(p.ioPerSecond()) + "/s") + ".",
                "Programs that open files will wait. Let it finish, or pause the program doing it."));
    }

    private void manyInstances(List<ProcessFinding> findings, List<ProcessInfo> processes) {
        Map<String, List<ProcessInfo>> byName = processes.stream()
                .collect(Collectors.groupingBy(p -> p.name().toLowerCase(Locale.ROOT)));
        for (List<ProcessInfo> group : byName.values()) {
            ProcessInfo first = group.getFirst();
            if (group.size() >= MANY_INSTANCES && !COMMON_MANY.contains(first.name().toLowerCase(Locale.ROOT))) {
                long memory = group.stream().mapToLong(ProcessInfo::memoryBytes).sum();
                findings.add(new ProcessFinding(Kind.MANY_INSTANCES, Level.INFO, first.pid(), first.displayName(),
                        group.size() + " copies of " + first.displayName() + " are running",
                        "Together they use " + SystemUnits.bytes(memory) + " of memory.",
                        "Browsers run one process per tab or extension. Closing tabs and windows you do not need frees them."));
            }
        }
    }

    // Helpers -----------------------------------------------------------------------------------

    private static <T> void trim(Deque<T> points, Instant now, java.util.function.Function<T, Instant> at) {
        Instant oldest = now.minus(HISTORY);
        while (!points.isEmpty() && at.apply(points.getFirst()).isBefore(oldest)) {
            points.removeFirst();
        }
    }

    private static <T> boolean sustained(Deque<T> points, java.util.function.Function<T, Instant> at) {
        return points != null && !points.isEmpty()
                && Duration.between(at.apply(points.getFirst()), at.apply(points.getLast())).compareTo(SUSTAINED) >= 0;
    }

    private static List<Point> recent(Deque<Point> points) {
        Instant from = points.getLast().at().minus(SUSTAINED);
        return points.stream().filter(p -> !p.at().isBefore(from)).toList();
    }

    private double averageSystem(boolean cpu) {
        Instant from = system.getLast().at().minus(SUSTAINED);
        return system.stream().filter(p -> !p.at().isBefore(from))
                .mapToDouble(p -> cpu ? p.cpu() : Math.max(0, p.diskActive())).average().orElse(0);
    }

    private static String top(List<ProcessInfo> processes, Comparator<ProcessInfo> by,
                              java.util.function.Function<ProcessInfo, String> value) {
        return processes.stream().filter(p -> p.pid() > 4).sorted(by.reversed()).limit(3)
                .map(p -> p.displayName() + " (" + value.apply(p) + ")").collect(Collectors.joining(", "));
    }

    private static String folderWord(String folder) {
        return folder.contains("temp") ? "temporary" : folder.contains("downloads") ? "downloads"
                : folder.contains("recycle") ? "Recycle Bin" : "public";
    }

    private static String count(int value) {
        return String.format(Locale.ROOT, "%,d", value).replace(',', ' ');
    }
}
