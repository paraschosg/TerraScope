package com.terrascope.processes;

import com.terrascope.model.process.NetConnection;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * One reading of the counters, before rates are worked out. Times are in 100 ns units.
 *
 * @param at          wall-clock time of the reading
 * @param nanoTime    {@link System#nanoTime()} at the reading, for intervals
 * @param processes   every process
 * @param idleTime    all processors idle, summed
 * @param kernelTime  all processors in kernel mode, summed (includes idle)
 * @param userTime    all processors in user mode, summed
 * @param cores       per logical processor: {idle, kernel (incl. idle), user}
 * @param memory      physical memory and commit
 * @param rates       disk, network and GPU rates Windows' performance counters worked out; negative when unknown
 * @param gpuByPid    share of the busiest graphics engine per process, 0..1
 * @param sockets     every TCP connection, listening socket and bound UDP port
 * @param images      path and description per process key, for processes TerraScope could open
 * @param users       user name per process key, where Windows tells
 * @param uptime      time since Windows started
 */
record RawSample(Instant at, long nanoTime, List<RawProcess> processes, long idleTime, long kernelTime, long userTime,
                 List<long[]> cores, Memory memory, Rates rates, Map<Long, Double> gpuByPid,
                 List<NetConnection> sockets, Map<String, Image> images, Map<String, String> users, Duration uptime) {

    /** Bytes. */
    record Memory(long total, long available, long cached, long commitUsed, long commitLimit, int handles,
                  int processes, int threads) {
    }

    /** Per-second rates; negative when the counter is missing. */
    record Rates(double diskRead, double diskWrite, double diskIdle, double netReceived, double netSent, double gpu) {
        static final Rates UNKNOWN = new Rates(-1, -1, -1, -1, -1, -1);
    }

    /** What the executable file says about itself. */
    record Image(String path, String description, String company, String product, String version) {
        static final Image UNKNOWN = new Image("", "", "", "", "");
    }
}
