package com.terrascope.model.system;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * The headline facts of a report, for the tiles at the top of the screen.
 *
 * @param computerName      e.g. "DESKTOP-4KQ2M7"
 * @param operatingSystem   e.g. "Windows 11 Pro"
 * @param osVersion         e.g. "24H2 (build 26100.2894)"; empty when unknown
 * @param model             manufacturer and model, e.g. "Dell XPS 15 9530"; empty when unknown
 * @param processor         e.g. "Intel(R) Core(TM) i7-13700H"
 * @param cores             physical cores; 0 when unknown
 * @param logicalProcessors logical processors (threads)
 * @param memoryTotalBytes  installed physical memory, bytes
 * @param uptime            time since Windows started; {@link Duration#ZERO} when unknown
 * @param disks             local volumes, by drive name
 */
public record SystemSummary(String computerName, String operatingSystem, String osVersion, String model,
                            String processor, int cores, int logicalProcessors, long memoryTotalBytes,
                            Duration uptime, List<DiskUsage> disks) {

    public SystemSummary {
        computerName = computerName == null ? "" : computerName;
        operatingSystem = operatingSystem == null ? "" : operatingSystem;
        osVersion = osVersion == null ? "" : osVersion;
        model = model == null ? "" : model;
        processor = processor == null ? "" : processor;
        cores = Math.max(0, cores);
        logicalProcessors = Math.max(0, logicalProcessors);
        memoryTotalBytes = Math.max(0, memoryTotalBytes);
        uptime = uptime == null || uptime.isNegative() ? Duration.ZERO : uptime;
        disks = List.copyOf(Objects.requireNonNull(disks, "disks"));
    }
}
