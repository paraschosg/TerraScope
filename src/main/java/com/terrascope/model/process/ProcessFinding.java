package com.terrascope.model.process;

import java.util.Objects;

/**
 * Something the analysis noticed about a process or the whole computer.
 *
 * @param kind        what rule found it
 * @param level       how much it matters
 * @param pid         the process it is about; 0 for the whole computer
 * @param processName the process's display name; empty for the whole computer
 * @param title       one line, e.g. "Chrome has used 38 % of the processor for 15 seconds"
 * @param detail      one or two sentences of evidence
 * @param advice      what to do about it, in plain words
 */
public record ProcessFinding(Kind kind, Level level, long pid, String processName, String title, String detail,
                             String advice) {

    public enum Level { INFO, WARNING }

    public enum Kind {
        /** The whole processor has been nearly full. */
        CPU_SATURATED,
        /** One process has used a large share of the processor for a while. */
        HIGH_CPU,
        /** Physical memory is nearly full. */
        MEMORY_PRESSURE,
        /** Windows has promised nearly all the memory it can. */
        COMMIT_HIGH,
        /** A process's private memory keeps growing: perhaps a leak. */
        MEMORY_GROWTH,
        /** A process holds an unusual number of handles: perhaps a handle leak. */
        HANDLE_LEAK,
        /** A program runs from a temporary or download folder. */
        UNUSUAL_LOCATION,
        /** A program (not part of Windows) accepts connections from other computers. */
        LISTENING,
        /** The disks have been busy nearly all the time. */
        DISK_BUSY,
        /** A process reads or writes a lot. */
        HEAVY_IO,
        /** Many copies of one program run. */
        MANY_INSTANCES
    }

    public ProcessFinding {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(level, "level");
        processName = Objects.requireNonNullElse(processName, "");
        Objects.requireNonNull(title, "title");
        detail = Objects.requireNonNullElse(detail, "");
        advice = Objects.requireNonNullElse(advice, "");
    }

    /** Identity across samples, so the screen can keep a finding steady while it holds. */
    public String key() {
        return kind + ":" + pid;
    }
}
