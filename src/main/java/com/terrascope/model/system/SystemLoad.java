package com.terrascope.model.system;

import java.time.Instant;
import java.util.Objects;

/**
 * How busy this computer is at one moment.
 *
 * @param at                when it was read
 * @param cpu               processor load of the whole machine, 0..1; negative when not known yet
 * @param memoryUsedBytes   physical memory in use, bytes
 * @param memoryTotalBytes  installed physical memory Windows can use, bytes
 */
public record SystemLoad(Instant at, double cpu, long memoryUsedBytes, long memoryTotalBytes) {

    public SystemLoad {
        Objects.requireNonNull(at, "at");
        cpu = cpu < 0 || Double.isNaN(cpu) ? -1 : Math.min(cpu, 1);
        memoryTotalBytes = Math.max(0, memoryTotalBytes);
        memoryUsedBytes = Math.clamp(memoryUsedBytes, 0, memoryTotalBytes);
    }

    public boolean cpuKnown() {
        return cpu >= 0;
    }

    /** 0..1; 0 when the total is unknown. */
    public double memoryFraction() {
        return memoryTotalBytes == 0 ? 0 : (double) memoryUsedBytes / memoryTotalBytes;
    }
}
