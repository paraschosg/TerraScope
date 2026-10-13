package com.terrascope.processes;

import com.terrascope.model.process.NetConnection;
import com.terrascope.model.process.PerformanceSample;
import com.terrascope.model.process.ProcessInfo;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static com.terrascope.processes.Samples.process;
import static com.terrascope.processes.Samples.sample;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RateMathTest {

    @Test
    void processorSharesComeFromTheIntervalAndTheProcessorCount() {
        // Two logical processors, one second: 20 000 000 units of capacity.
        RawSample before = sample(0, List.of(process(0, "", 0, 0, 0, 0, 0), process(6100, "chrome.exe", 1_000_000, 100, 100, 0, 10),
                process(7000, "idle.exe", 5_000_000, 100, 100, 0, 10)), 10_000_000, 10_000_000, List.of(), Map.of());
        RawSample after = sample(1, List.of(process(0, "", 0, 0, 0, 0, 0), process(6100, "chrome.exe", 6_000_000, 300, 400, 4096, 12),
                process(7000, "idle.exe", 5_000_000, 100, 100, 0, 10), process(8000, "new.exe", 9_000_000, 50, 60, 100, 5)),
                25_000_000, 15_000_000, List.of(
                new NetConnection("TCP", "0.0.0.0", 80, "", 0, NetConnection.LISTENING, 6100),
                new NetConnection("TCP", "10.0.0.2", 5000, "1.2.3.4", 443, "Established", 6100),
                new NetConnection("UDP", "0.0.0.0", 53, "", 0, NetConnection.BOUND, 6100)),
                Map.of());
        List<ProcessInfo> list = RateMath.processes(before, after, 7000);
        assertEquals(List.of(6100L, 7000L, 8000L), list.stream().map(ProcessInfo::pid).toList(), "the idle process is left out");
        ProcessInfo chrome = list.getFirst();
        assertEquals(0.25, chrome.cpu(), 1e-9, "5 000 000 of 20 000 000");
        assertEquals(4096, chrome.readPerSecond());
        assertEquals(300, chrome.memoryBytes());
        assertEquals(400, chrome.committedBytes());
        assertEquals(1, chrome.connections());
        assertEquals(2, chrome.listening());
        assertEquals(0.4, chrome.gpu(), 1e-9);
        assertEquals(Duration.ofMillis(600), chrome.cpuTime());
        assertEquals(0, list.get(2).cpu(), "a process seen for the first time has no rate yet");
        assertTrue(list.get(1).self());
        assertFalse(chrome.self());
        assertEquals(0, list.get(1).gpu(), "GPU known for the machine, idle for this process");
    }

    @Test
    void theWholeMachine() {
        RawSample before = sample(0, List.of(process(0, "", 0, 0, 0, 0, 0), process(10, "a.exe", 0, 0, 0, 0, 1)),
                10_000_000, 10_000_000, List.of(), Map.of());
        RawSample after = sample(1, List.of(process(0, "", 0, 0, 0, 0, 0), process(10, "a.exe", 0, 0, 0, 0, 1)),
                25_000_000, 15_000_000, List.of(), Map.of());
        PerformanceSample p = RateMath.performance(before, after);
        assertEquals(0.25, p.cpu(), 1e-9, "busy 5 of 20 million units");
        assertEquals(2, p.cores().size());
        assertEquals(0.25, p.cores().getFirst(), 1e-9);
        assertEquals(10L << 30, p.memoryUsedBytes());
        assertEquals(0.625, p.memoryFraction(), 1e-9);
        assertEquals(0.6, p.commitFraction(), 1e-9);
        assertEquals(0.25, p.diskActive(), 1e-9, "75 % idle");
        assertEquals(1000, p.diskReadPerSecond());
        assertEquals(400, p.netSentPerSecond());
        assertEquals(1, p.processes(), "without the idle process");
        assertEquals(50_000, p.handles());
        assertEquals(Duration.ofHours(30), p.uptime());
    }
}
