package com.terrascope.processes;

/**
 * One entry of {@code SYSTEM_PROCESS_INFORMATION}, as counters (not rates). Times are in 100 ns units;
 * {@code createTime} is a Windows FILETIME (100 ns since 1601), 0 for the kernel's own processes.
 */
record RawProcess(long pid, long parentPid, String name, long createTime, long userTime, long kernelTime,
                  long privateWorkingSet, long workingSet, long committed, int threads, int handles, int session,
                  long readBytes, long writeBytes, long otherBytes) {

    /** 100 ns intervals between 1601-01-01 and 1970-01-01. */
    static final long EPOCH_DIFFERENCE = 116_444_736_000_000_000L;

    long cpuTime() {
        return userTime + kernelTime;
    }

    /** Milliseconds since 1970; 0 for the kernel's processes. */
    long startedMillis() {
        return createTime <= EPOCH_DIFFERENCE ? 0 : (createTime - EPOCH_DIFFERENCE) / 10_000;
    }

    /** pid and start time: a process id is reused, the pair is not. */
    String key() {
        return pid + "@" + startedMillis();
    }
}
