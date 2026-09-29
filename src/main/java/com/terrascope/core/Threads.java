package com.terrascope.core;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/** The app's shared executors. All threads are daemon threads. */
public final class Threads {

    private static final ExecutorService IO =
            Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("terrascope-io-", 0).factory());

    private static final ExecutorService CPU = Executors.newFixedThreadPool(
            Math.max(2, Runtime.getRuntime().availableProcessors() - 1), daemon("terrascope-cpu-"));

    private static final ScheduledExecutorService TIMER =
            Executors.newSingleThreadScheduledExecutor(daemon("terrascope-timer-"));

    private Threads() {
    }

    /** Blocking work: files, JDBC, sockets, processes. One virtual thread per task. */
    public static ExecutorService io() {
        return IO;
    }

    /** CPU-bound work: dissection, statistics, filtering. */
    public static ExecutorService cpu() {
        return CPU;
    }

    /** Timing only. Tasks must hand real work to {@link #io()} or {@link #cpu()}. */
    public static ScheduledExecutorService timer() {
        return TIMER;
    }

    public static ThreadFactory daemon(String prefix) {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }
}
