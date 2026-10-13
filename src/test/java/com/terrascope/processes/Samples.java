package com.terrascope.processes;

import com.terrascope.model.process.NetConnection;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Builds readings for tests. */
final class Samples {

    static final Instant T0 = Instant.parse("2026-09-30T08:41:00Z");
    /** A FILETIME for 2026-09-30T08:00:00Z. */
    static final long CREATED = RawProcess.EPOCH_DIFFERENCE + Instant.parse("2026-09-30T08:00:00Z").toEpochMilli() * 10_000;

    private Samples() {
    }

    static RawProcess process(long pid, String name, long cpuTime100ns, long privateWs, long committed, long readBytes,
                              int handles) {
        return new RawProcess(pid, 4, name, pid == 0 ? 0 : CREATED + pid, cpuTime100ns, 0, privateWs, privateWs * 2,
                committed, 4, handles, 1, readBytes, 0, 0);
    }

    /** A reading {@code second} seconds after T0. */
    static RawSample sample(int second, List<RawProcess> processes, long idle, long busy, List<NetConnection> sockets,
                            Map<String, RawSample.Image> images) {
        List<long[]> cores = new ArrayList<>();
        cores.add(new long[]{idle / 2, busy / 2 + idle / 2, 0});
        cores.add(new long[]{idle / 2, busy / 2 + idle / 2, 0});
        return new RawSample(T0.plusSeconds(second), second * 1_000_000_000L, processes, idle, busy + idle, 0, cores,
                new RawSample.Memory(16L << 30, 6L << 30, 2L << 30, 12L << 30, 20L << 30, 50_000, processes.size(), 900),
                new RawSample.Rates(1000, 2000, 75, 300, 400, 0.2), Map.of(6100L, 0.4), sockets, images,
                new HashMap<>(), Duration.ofHours(30));
    }
}
