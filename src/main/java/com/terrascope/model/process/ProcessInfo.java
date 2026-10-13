package com.terrascope.model.process;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * One running process at one moment.
 *
 * @param pid              process id
 * @param parentPid        the process that started it (it may have exited since); 0 when none
 * @param name             the executable's file name, e.g. "chrome.exe"; "System", "Idle" for the kernel
 * @param description      the executable's file description, e.g. "Google Chrome"; empty when unknown
 * @param path             full path of the executable; empty when Windows does not tell (protected processes)
 * @param started          when it started; {@link Instant#EPOCH} for the kernel's own processes
 * @param cpu              share of the whole processor (all cores) over the last interval, 0..1
 * @param cpuTime          processor time used since it started
 * @param memoryBytes      private working set: memory only this process uses, in RAM now (what Task Manager shows)
 * @param workingSetBytes  all memory in RAM now, including memory shared with other processes
 * @param committedBytes   private memory Windows has promised it, in RAM or the page file
 * @param readPerSecond    bytes read per second (files, disks, devices and the network)
 * @param writePerSecond   bytes written per second
 * @param gpu              share of the busiest graphics engine, 0..1; negative when unknown
 * @param threads          threads
 * @param handles          open handles
 * @param session          Windows session; 0 for services
 * @param user             "DESKTOP\\alex", "NT AUTHORITY\\SYSTEM"; empty when Windows does not tell
 * @param connections      TCP connections it has open (not counting listening sockets)
 * @param listening        TCP ports it listens on plus UDP ports it has bound
 * @param self             true for TerraScope itself
 */
public record ProcessInfo(long pid, long parentPid, String name, String description, String path, Instant started,
                          double cpu, Duration cpuTime, long memoryBytes, long workingSetBytes, long committedBytes,
                          long readPerSecond, long writePerSecond, double gpu, int threads, int handles, int session,
                          String user, int connections, int listening, boolean self) {

    public ProcessInfo {
        name = Objects.requireNonNullElse(name, "");
        description = Objects.requireNonNullElse(description, "");
        path = Objects.requireNonNullElse(path, "");
        started = Objects.requireNonNullElse(started, Instant.EPOCH);
        cpuTime = Objects.requireNonNullElse(cpuTime, Duration.ZERO);
        user = Objects.requireNonNullElse(user, "");
        cpu = Double.isNaN(cpu) ? 0 : Math.clamp(cpu, 0, 1);
        gpu = Double.isNaN(gpu) || gpu < 0 ? -1 : Math.min(gpu, 1);
    }

    /** The description when there is one, otherwise the file name: "Google Chrome", "svchost.exe". */
    public String displayName() {
        return description.isEmpty() ? name : description;
    }

    /** Identity across samples: a process id is reused by Windows, the pair with the start time is not. */
    public String key() {
        return key(pid, started);
    }

    public static String key(long pid, Instant started) {
        return pid + "@" + started.toEpochMilli();
    }

    public long ioPerSecond() {
        return readPerSecond + writePerSecond;
    }

    /** Session 0 holds services and Windows itself. */
    public boolean service() {
        return session == 0;
    }
}
