package com.terrascope.processes;

import com.terrascope.model.process.NetConnection;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_INT_UNALIGNED;
import static java.lang.foreign.ValueLayout.JAVA_LONG_UNALIGNED;

/**
 * Reads Windows directly: {@code NtQuerySystemInformation} for every process and per-processor
 * times, {@code GetSystemTimes}, {@code K32GetPerformanceInfo} for memory and totals, the
 * performance counters for disk, network and GPU, and the TCP/UDP tables. Executable paths and
 * user names are looked up once per process. A reading takes a few milliseconds.
 */
final class NativeProbe implements Probe {

    /** {@code SYSTEM_PROCESSOR_PERFORMANCE_INFORMATION}: idle, kernel, user, two reserved, a ULONG, padding. */
    static final int CORE_ENTRY = 48;
    /** {@code PERFORMANCE_INFORMATION} on 64-bit Windows. */
    static final int PERFORMANCE_INFORMATION = 104;

    private final WinApi api;
    private final PerfCounters counters;
    private final Images images;
    private final Map<String, RawSample.Image> imageByKey = new HashMap<>();
    private final Map<String, String> userByKey = new HashMap<>();
    private int bufferSize = 1 << 20;

    NativeProbe(WinApi api) {
        this.api = api;
        this.counters = new PerfCounters(api);
        this.images = new Images(api);
    }

    @Override
    public RawSample read() {
        Instant at = Instant.now();
        long nano = System.nanoTime();
        List<RawProcess> processes = processes();
        long[] times = systemTimes();
        List<long[]> cores = cores();
        RawSample.Memory memory = memory();
        PerfCounters.Reading rates = counters.read();
        List<NetConnection> sockets = Sockets.read(api);
        Set<String> alive = new HashSet<>();
        Map<String, RawSample.Image> imagesNow = new HashMap<>();
        Map<String, String> usersNow = new HashMap<>();
        for (RawProcess p : processes) {
            String key = p.key();
            alive.add(key);
            imagesNow.put(key, imageByKey.computeIfAbsent(key, k -> images.of(p.pid())));
            usersNow.put(key, userByKey.computeIfAbsent(key, k -> user(p.pid())));
        }
        imageByKey.keySet().retainAll(alive);
        userByKey.keySet().retainAll(alive);
        return new RawSample(at, nano, processes, times[0], times[1], times[2], cores, memory, rates.rates(),
                rates.gpuByPid(), sockets, imagesNow, usersNow, uptime());
    }

    @Override
    public RawSample.Image image(long pid) {
        return images.of(pid);
    }

    private List<RawProcess> processes() {
        int[] size = {bufferSize};
        List<RawProcess> list = list(api, size);
        bufferSize = size[0];
        return list;
    }

    /**
     * Every process, read on its own (for checks outside sampling).
     *
     * @param size the buffer size to start with; grown when Windows asks for more
     * @throws IllegalStateException when the list cannot be read
     */
    static List<RawProcess> list(WinApi api, int[] size) {
        for (int attempt = 0; attempt < 5; attempt++) {
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment buffer = arena.allocate(size[0], 8);
                MemorySegment returned = arena.allocate(JAVA_INT);
                int status = (int) api.ntQuerySystemInformation.invokeExact(WinApi.SYSTEM_PROCESS_INFORMATION, buffer,
                        size[0], returned);
                if (status == WinApi.STATUS_INFO_LENGTH_MISMATCH) {
                    size[0] = Math.max(size[0] * 2, returned.get(JAVA_INT, 0) + (1 << 16));
                    continue;
                }
                if (status != 0) {
                    throw new IllegalStateException("NtQuerySystemInformation returned 0x" + Integer.toHexString(status));
                }
                return ProcessTable.parse(buffer.asSlice(0, Integer.toUnsignedLong(returned.get(JAVA_INT, 0))));
            } catch (IllegalStateException e) {
                throw e;
            } catch (Throwable e) {
                throw new IllegalStateException("The process list could not be read", e);
            }
        }
        throw new IllegalStateException("The process list kept growing while it was read");
    }

    private long[] systemTimes() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment idle = arena.allocate(8, 8);
            MemorySegment kernel = arena.allocate(8, 8);
            MemorySegment user = arena.allocate(8, 8);
            int ok = (int) api.getSystemTimes.invokeExact(idle, kernel, user);
            if (ok == 0) {
                return new long[3];
            }
            return new long[]{idle.get(JAVA_LONG_UNALIGNED, 0), kernel.get(JAVA_LONG_UNALIGNED, 0),
                    user.get(JAVA_LONG_UNALIGNED, 0)};
        } catch (Throwable e) {
            return new long[3];
        }
    }

    private List<long[]> cores() {
        List<long[]> cores = new ArrayList<>();
        int capacity = Math.max(1, Runtime.getRuntime().availableProcessors()) * 2 + 8;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment buffer = arena.allocate((long) capacity * CORE_ENTRY, 8);
            MemorySegment returned = arena.allocate(JAVA_INT);
            int status = (int) api.ntQuerySystemInformation.invokeExact(WinApi.SYSTEM_PROCESSOR_PERFORMANCE_INFORMATION,
                    buffer, capacity * CORE_ENTRY, returned);
            if (status != 0) {
                return cores;
            }
            int count = returned.get(JAVA_INT, 0) / CORE_ENTRY;
            for (int i = 0; i < count; i++) {
                long at = (long) i * CORE_ENTRY;
                cores.add(new long[]{buffer.get(JAVA_LONG_UNALIGNED, at), buffer.get(JAVA_LONG_UNALIGNED, at + 8),
                        buffer.get(JAVA_LONG_UNALIGNED, at + 16)});
            }
        } catch (Throwable e) {
            cores.clear();
        }
        return cores;
    }

    private RawSample.Memory memory() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment info = arena.allocate(PERFORMANCE_INFORMATION, 8);
            info.set(JAVA_INT, 0, PERFORMANCE_INFORMATION);
            int ok = (int) api.getPerformanceInfo.invokeExact(info, PERFORMANCE_INFORMATION);
            if (ok == 0) {
                return new RawSample.Memory(0, 0, 0, 0, 0, 0, 0, 0);
            }
            long page = info.get(JAVA_LONG_UNALIGNED, 80);
            return new RawSample.Memory(
                    info.get(JAVA_LONG_UNALIGNED, 32) * page,
                    info.get(JAVA_LONG_UNALIGNED, 40) * page,
                    info.get(JAVA_LONG_UNALIGNED, 48) * page,
                    info.get(JAVA_LONG_UNALIGNED, 8) * page,
                    info.get(JAVA_LONG_UNALIGNED, 16) * page,
                    info.get(JAVA_INT_UNALIGNED, 88),
                    info.get(JAVA_INT_UNALIGNED, 92),
                    info.get(JAVA_INT_UNALIGNED, 96));
        } catch (Throwable e) {
            return new RawSample.Memory(0, 0, 0, 0, 0, 0, 0, 0);
        }
    }

    private Duration uptime() {
        try {
            return Duration.ofMillis((long) api.getTickCount64.invokeExact());
        } catch (Throwable e) {
            return Duration.ZERO;
        }
    }

    private static String user(long pid) {
        if (pid <= 4) {
            return "NT AUTHORITY\\SYSTEM";
        }
        try {
            return ProcessHandle.of(pid).flatMap(h -> h.info().user()).orElse("");
        } catch (RuntimeException e) {
            return "";
        }
    }

    @Override
    public void close() {
        counters.close();
    }
}
