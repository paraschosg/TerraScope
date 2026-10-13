package com.terrascope.processes;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_DOUBLE_UNALIGNED;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_INT_UNALIGNED;

/**
 * Disk, network and GPU rates from Windows' performance counters (PDH). Counters are added by their
 * English names ({@code PdhAddEnglishCounterW}), so they work whatever the display language. A
 * counter Windows does not have (GPU on old drivers) reads as unknown. Not thread-safe: one sampler
 * thread uses it.
 */
final class PerfCounters implements AutoCloseable {

    static final String DISK_READ = "\\PhysicalDisk(_Total)\\Disk Read Bytes/sec";
    static final String DISK_WRITE = "\\PhysicalDisk(_Total)\\Disk Write Bytes/sec";
    static final String DISK_IDLE = "\\PhysicalDisk(_Total)\\% Idle Time";
    static final String NET_RECEIVED = "\\Network Interface(*)\\Bytes Received/sec";
    static final String NET_SENT = "\\Network Interface(*)\\Bytes Sent/sec";
    static final String GPU_ENGINE = "\\GPU Engine(*)\\Utilization Percentage";
    /** {@code PDH_FMT_COUNTERVALUE_ITEM_W}: name pointer, then status and the double. */
    static final int ITEM_SIZE = 24;
    private static final Pattern GPU_INSTANCE = Pattern.compile("pid_(\\d+)_.*engtype_(.+)$");

    private final WinApi api;
    private final Arena arena = Arena.ofShared();
    private final MemorySegment query;
    private final Map<String, MemorySegment> counters = new HashMap<>();

    /** Per-second rates and the GPU split by process. */
    record Reading(RawSample.Rates rates, Map<Long, Double> gpuByPid) {
    }

    PerfCounters(WinApi api) {
        this.api = api;
        MemorySegment handle = MemorySegment.NULL;
        try {
            MemorySegment out = arena.allocate(ADDRESS);
            int status = (int) api.pdhOpenQuery.invokeExact(MemorySegment.NULL, 0L, out);
            if (status == 0) {
                handle = out.get(ADDRESS, 0);
                for (String path : new String[]{DISK_READ, DISK_WRITE, DISK_IDLE, NET_RECEIVED, NET_SENT, GPU_ENGINE}) {
                    MemorySegment counter = arena.allocate(ADDRESS);
                    int added = (int) api.pdhAddEnglishCounter.invokeExact(handle, WinApi.wide(arena, path), 0L, counter);
                    if (added == 0) {
                        counters.put(path, counter.get(ADDRESS, 0));
                    }
                }
                int collected = (int) api.pdhCollectQueryData.invokeExact(handle);
                if (collected != 0) {
                    counters.clear();
                }
            }
        } catch (Throwable e) {
            counters.clear();
        }
        this.query = handle;
    }

    Reading read() {
        if (query.equals(MemorySegment.NULL) || counters.isEmpty()) {
            return new Reading(RawSample.Rates.UNKNOWN, Map.of());
        }
        try {
            int collected = (int) api.pdhCollectQueryData.invokeExact(query);
            if (collected != 0) {
                return new Reading(RawSample.Rates.UNKNOWN, Map.of());
            }
        } catch (Throwable e) {
            return new Reading(RawSample.Rates.UNKNOWN, Map.of());
        }
        Map<String, Double> gpuInstances = new HashMap<>();
        double diskRead = sum(DISK_READ, null);
        double diskWrite = sum(DISK_WRITE, null);
        double diskIdle = sum(DISK_IDLE, null);
        double received = sum(NET_RECEIVED, null);
        double sent = sum(NET_SENT, null);
        double gpuTotal = -1;
        Map<Long, Double> gpuByPid = Map.of();
        if (sum(GPU_ENGINE, gpuInstances) >= 0) {
            gpuByPid = gpuByProcess(gpuInstances);
            gpuTotal = gpuTotal(gpuInstances);
        }
        return new Reading(new RawSample.Rates(diskRead, diskWrite, diskIdle, received, sent, gpuTotal), gpuByPid);
    }

    /** Sum over the counter's instances; -1 when unknown. Fills {@code instances} with each value when given. */
    private double sum(String path, Map<String, Double> instances) {
        MemorySegment counter = counters.get(path);
        if (counter == null) {
            return -1;
        }
        try (Arena call = Arena.ofConfined()) {
            MemorySegment size = call.allocate(JAVA_INT);
            MemorySegment count = call.allocate(JAVA_INT);
            size.set(JAVA_INT, 0, 0);
            int status = (int) api.pdhGetFormattedCounterArray.invokeExact(counter, WinApi.PDH_FMT_DOUBLE, size, count,
                    MemorySegment.NULL);
            if (status != WinApi.PDH_MORE_DATA && status != 0) {
                return -1;
            }
            int bytes = size.get(JAVA_INT, 0);
            if (bytes == 0) {
                return 0;
            }
            MemorySegment items = call.allocate(bytes, 8);
            status = (int) api.pdhGetFormattedCounterArray.invokeExact(counter, WinApi.PDH_FMT_DOUBLE, size, count, items);
            if (status != 0) {
                return -1;
            }
            double total = 0;
            int n = count.get(JAVA_INT, 0);
            for (int i = 0; i < n; i++) {
                long at = (long) i * ITEM_SIZE;
                int itemStatus = items.get(JAVA_INT_UNALIGNED, at + 8);
                if (itemStatus != 0 && itemStatus != 1) {
                    continue;
                }
                double value = items.get(JAVA_DOUBLE_UNALIGNED, at + 16);
                if (Double.isNaN(value) || value < 0) {
                    continue;
                }
                total += value;
                if (instances != null) {
                    instances.merge(WinApi.readWide(items.get(ADDRESS, at)), value, Double::sum);
                }
            }
            return total;
        } catch (Throwable e) {
            return -1;
        }
    }

    /** Per process: the busiest engine type's utilisation (as Task Manager does), 0..1. */
    static Map<Long, Double> gpuByProcess(Map<String, Double> instances) {
        Map<String, Double> byPidAndEngine = new HashMap<>();
        for (Map.Entry<String, Double> entry : instances.entrySet()) {
            Matcher m = GPU_INSTANCE.matcher(entry.getKey());
            if (m.find()) {
                byPidAndEngine.merge(m.group(1) + "|" + m.group(2), entry.getValue(), Double::sum);
            }
        }
        Map<Long, Double> byPid = new HashMap<>();
        for (Map.Entry<String, Double> entry : byPidAndEngine.entrySet()) {
            long pid = Long.parseLong(entry.getKey().substring(0, entry.getKey().indexOf('|')));
            byPid.merge(pid, Math.min(1, entry.getValue() / 100), Math::max);
        }
        return byPid;
    }

    /** The whole GPU: the busiest engine type summed over all processes, 0..1. */
    static double gpuTotal(Map<String, Double> instances) {
        Map<String, Double> byEngine = new HashMap<>();
        for (Map.Entry<String, Double> entry : instances.entrySet()) {
            Matcher m = GPU_INSTANCE.matcher(entry.getKey());
            if (m.find()) {
                byEngine.merge(m.group(2), entry.getValue(), Double::sum);
            }
        }
        return byEngine.values().stream().mapToDouble(v -> Math.min(1, v / 100)).max().orElse(0);
    }

    @Override
    public void close() {
        try {
            if (!query.equals(MemorySegment.NULL)) {
                int ignored = (int) api.pdhCloseQuery.invokeExact(query);
            }
        } catch (Throwable e) {
            // Closing on the way out; nothing to do.
        } finally {
            arena.close();
        }
    }
}
