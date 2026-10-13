package com.terrascope.model.process;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * How busy the whole computer was over one sampling interval.
 *
 * @param at                  end of the interval
 * @param cpu                 processor use of all cores together, 0..1
 * @param cores               use of each logical processor, 0..1, in processor order
 * @param memoryUsedBytes     physical memory in use
 * @param memoryTotalBytes    physical memory Windows can use
 * @param memoryCachedBytes   memory holding the file cache (given back when programs need it)
 * @param commitUsedBytes     memory promised to programs (RAM plus page file)
 * @param commitLimitBytes    the most Windows can promise before the page file grows or allocations fail
 * @param diskReadPerSecond   bytes read from all physical disks per second; negative when unknown
 * @param diskWritePerSecond  bytes written per second; negative when unknown
 * @param diskActive          share of time the busiest moment the disks were working, 0..1; negative when unknown
 * @param netReceivedPerSecond bytes received on all network adapters per second; negative when unknown
 * @param netSentPerSecond    bytes sent per second; negative when unknown
 * @param gpu                 share of the busiest graphics engine, 0..1; negative when unknown
 * @param processes           running processes
 * @param threads             threads of all processes
 * @param handles             open handles of all processes
 * @param uptime              time since Windows started
 */
public record PerformanceSample(Instant at, double cpu, List<Double> cores, long memoryUsedBytes, long memoryTotalBytes,
                                long memoryCachedBytes, long commitUsedBytes, long commitLimitBytes,
                                long diskReadPerSecond, long diskWritePerSecond, double diskActive,
                                long netReceivedPerSecond, long netSentPerSecond, double gpu, int processes,
                                int threads, int handles, Duration uptime) {

    public PerformanceSample {
        Objects.requireNonNull(at, "at");
        cpu = clamp(cpu);
        cores = cores.stream().map(PerformanceSample::clamp).toList();
        memoryTotalBytes = Math.max(0, memoryTotalBytes);
        memoryUsedBytes = Math.clamp(memoryUsedBytes, 0, memoryTotalBytes);
        diskActive = diskActive < 0 || Double.isNaN(diskActive) ? -1 : Math.min(diskActive, 1);
        gpu = gpu < 0 || Double.isNaN(gpu) ? -1 : Math.min(gpu, 1);
        uptime = Objects.requireNonNullElse(uptime, Duration.ZERO);
    }

    public double memoryFraction() {
        return memoryTotalBytes == 0 ? 0 : (double) memoryUsedBytes / memoryTotalBytes;
    }

    public double commitFraction() {
        return commitLimitBytes <= 0 ? 0 : Math.min(1, (double) commitUsedBytes / commitLimitBytes);
    }

    public boolean diskKnown() {
        return diskReadPerSecond >= 0 && diskWritePerSecond >= 0;
    }

    public boolean networkKnown() {
        return netReceivedPerSecond >= 0 && netSentPerSecond >= 0;
    }

    public boolean gpuKnown() {
        return gpu >= 0;
    }

    private static double clamp(double value) {
        return Double.isNaN(value) ? 0 : Math.clamp(value, 0, 1);
    }
}
