package com.terrascope.processes;

import com.terrascope.model.process.NetConnection;
import com.terrascope.model.process.PerformanceSample;
import com.terrascope.model.process.ProcessFinding;
import com.terrascope.model.process.ProcessFinding.Kind;
import com.terrascope.model.process.ProcessInfo;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnalyzerTest {

    private static final Instant T0 = Samples.T0;
    private static final long MB = 1024L * 1024;

    private static ProcessInfo p(long pid, String name, String path, double cpu, long committed, long io, int handles) {
        return new ProcessInfo(pid, 4, name, "", path, T0.minusSeconds(3600), cpu, Duration.ZERO, committed, committed,
                committed, io, 0, -1, 4, handles, 1, "", 0, 0, false);
    }

    private static PerformanceSample perf(int second, double cpu, double memory, double commit, double disk) {
        long total = 16L << 30;
        return new PerformanceSample(T0.plusSeconds(second), cpu, List.of(cpu, cpu, cpu, cpu), (long) (total * memory), total,
                0, (long) (20e9 * commit), 20_000_000_000L, 0, 0, disk, 0, 0, -1, 10, 100, 1000, Duration.ZERO);
    }

    /** Feeds {@code seconds} snapshots and returns the findings of the last one. */
    private static List<ProcessFinding> run(Analyzer analyzer, int seconds, IntFunction<PerformanceSample> perf,
                                            IntFunction<List<ProcessInfo>> processes, List<NetConnection> sockets) {
        List<ProcessFinding> last = List.of();
        for (int s = 0; s <= seconds; s++) {
            last = analyzer.update(perf.apply(s), processes.apply(s), sockets);
        }
        return last;
    }

    private static List<Kind> kinds(List<ProcessFinding> findings) {
        return findings.stream().map(ProcessFinding::kind).toList();
    }

    @Test
    void loadIsReportedOnlyWhenItLasts() {
        Analyzer analyzer = new Analyzer("C:\\Windows");
        List<ProcessFinding> early = run(analyzer, 10, s -> perf(s, 0.95, 0.5, 0.5, 0.95),
                s -> List.of(p(100, "miner.exe", "C:\\Program Files\\M\\miner.exe", 0.6, 100 * MB, 0, 100)), List.of());
        assertTrue(early.isEmpty(), "ten seconds is a burst, not a pattern: " + early);
        List<ProcessFinding> later = new ArrayList<>();
        for (int s = 11; s <= 16; s++) {
            later = analyzer.update(perf(s, 0.95, 0.5, 0.5, 0.95),
                    List.of(p(100, "miner.exe", "C:\\Program Files\\M\\miner.exe", 0.6, 100 * MB, 0, 100)), List.of());
        }
        assertEquals(List.of(Kind.CPU_SATURATED, Kind.HIGH_CPU, Kind.DISK_BUSY), kinds(later));
        assertEquals("miner.exe has used 60 % of the processor for 15 seconds", later.get(1).title());
        assertEquals(ProcessFinding.Level.WARNING, later.get(1).level());
        assertEquals(100, later.get(1).pid());
    }

    @Test
    void oneBusyCoreIsInformation() {
        List<ProcessFinding> findings = run(new Analyzer("C:\\Windows"), 16, s -> perf(s, 0.3, 0.5, 0.5, 0.1),
                s -> List.of(p(200, "loop.exe", "C:\\Tools\\loop.exe", 0.24, 10 * MB, 0, 100)), List.of());
        assertEquals(List.of(Kind.HIGH_CPU), kinds(findings));
        assertEquals("loop.exe keeps one processor core fully busy", findings.getFirst().title());
        assertEquals(ProcessFinding.Level.INFO, findings.getFirst().level());
    }

    @Test
    void memoryAndCommitPressureAreImmediate() {
        List<ProcessFinding> findings = new Analyzer("C:\\Windows").update(perf(0, 0.1, 0.92, 0.95, 0),
                List.of(p(300, "big.exe", "C:\\Big\\big.exe", 0, 4L << 30, 0, 10)), List.of());
        assertEquals(List.of(Kind.MEMORY_PRESSURE, Kind.COMMIT_HIGH), kinds(findings));
        assertTrue(findings.getFirst().detail().contains("big.exe (4 GB)"));
    }

    @Test
    void steadyGrowthIsALeakButOneJumpIsNot() {
        Analyzer analyzer = new Analyzer("C:\\Windows");
        List<ProcessFinding> findings = run(analyzer, 150, s -> perf(s, 0.1, 0.5, 0.5, 0),
                s -> List.of(
                        p(400, "leaky.exe", "C:\\App\\leaky.exe", 0, 300 * MB + s * 2 * MB, 0, 100),
                        p(401, "jumpy.exe", "C:\\App\\jumpy.exe", 0, s < 140 ? 300 * MB : 900 * MB, 0, 100)),
                List.of());
        assertEquals(List.of(Kind.MEMORY_GROWTH), kinds(findings));
        ProcessFinding leak = findings.getFirst();
        assertEquals(400, leak.pid());
        assertTrue(leak.title().startsWith("leaky.exe keeps using more memory: +"), leak.title());
    }

    @Test
    void handlesLocationsListenersInstances() {
        List<ProcessInfo> processes = new ArrayList<>();
        processes.add(p(500, "handles.exe", "C:\\App\\handles.exe", 0, MB, 0, 12_000));
        processes.add(p(4, "System", "", 0, MB, 0, 50_000));
        processes.add(p(501, "setup.exe", "C:\\Users\\sam\\AppData\\Local\\Temp\\x\\setup.exe", 0, MB, 0, 10));
        processes.add(p(502, "server.exe", "C:\\Dev\\server.exe", 0, MB, 0, 10));
        processes.add(p(503, "svchost.exe", "C:\\Windows\\System32\\svchost.exe", 0, MB, 0, 10));
        processes.add(p(504, "mysqld.exe", "", 0, MB, 0, 10));
        processes.add(p(505, "local.exe", "C:\\Dev\\local.exe", 0, MB, 0, 10));
        for (int i = 0; i < 45; i++) {
            processes.add(p(1000 + i, "chrome.exe", "C:\\Chrome\\chrome.exe", 0, 10 * MB, 0, 10));
        }
        for (int i = 0; i < 60; i++) {
            processes.add(p(2000 + i, "svchost.exe", "C:\\Windows\\System32\\svchost.exe", 0, MB, 0, 10));
        }
        List<NetConnection> sockets = List.of(
                new NetConnection("TCP", "0.0.0.0", 3000, "", 0, NetConnection.LISTENING, 502),
                new NetConnection("TCP", "::", 3001, "", 0, NetConnection.LISTENING, 502),
                new NetConnection("TCP", "0.0.0.0", 135, "", 0, NetConnection.LISTENING, 503),
                new NetConnection("TCP", "0.0.0.0", 3306, "", 0, NetConnection.LISTENING, 504),
                new NetConnection("TCP", "127.0.0.1", 9000, "", 0, NetConnection.LISTENING, 505),
                new NetConnection("UDP", "0.0.0.0", 5353, "", 0, NetConnection.BOUND, 505));
        List<ProcessFinding> findings = new Analyzer("C:\\Windows\\").update(perf(0, 0.1, 0.5, 0.5, 0), processes, sockets);
        assertEquals(List.of(Kind.UNUSUAL_LOCATION, Kind.HANDLE_LEAK, Kind.LISTENING, Kind.LISTENING, Kind.MANY_INSTANCES),
                kinds(findings));
        assertEquals("setup.exe runs from a temporary folder", findings.getFirst().title());
        List<String> listeners = findings.stream().filter(f -> f.kind() == Kind.LISTENING).map(ProcessFinding::processName).toList();
        assertEquals(List.of("mysqld.exe", "server.exe"), listeners,
                "not Windows' own services, not loopback-only, not UDP; a program whose path is hidden still counts");
        assertTrue(findings.stream().anyMatch(f -> f.detail().equals("Listening on every network on TCP ports 3000, 3001.")));
        assertEquals("45 copies of chrome.exe are running", findings.getLast().title());
        assertFalse(findings.stream().anyMatch(f -> f.processName().equals("System")), "System's handles are normal");
    }

    @Test
    void historyIsForgottenForExitedProcesses() {
        Analyzer analyzer = new Analyzer("C:\\Windows");
        run(analyzer, 14, s -> perf(s, 0.1, 0.5, 0.5, 0),
                s -> List.of(p(600, "a.exe", "C:\\a.exe", 0.6, MB, 0, 10)), List.of());
        // Same pid, new process (another start time): its 15 seconds start again.
        ProcessInfo reused = new ProcessInfo(600, 4, "a.exe", "", "C:\\a.exe", T0.plusSeconds(14), 0.6, Duration.ZERO, MB,
                MB, MB, 0, 0, -1, 4, 10, 1, "", 0, 0, false);
        List<ProcessFinding> findings = analyzer.update(perf(16, 0.1, 0.5, 0.5, 0), List.of(reused), List.of());
        assertTrue(findings.isEmpty(), findings.toString());
    }
}
