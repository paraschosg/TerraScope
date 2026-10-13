package com.terrascope.processes;

import com.terrascope.model.process.NetConnection;
import com.terrascope.model.process.PerformanceSample;
import com.terrascope.model.process.ProcessInfo;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Works out rates from two readings: each process's share of the processor and its I/O per
 * second, each core's use, the whole machine's. Pure.
 */
final class RateMath {

    private RateMath() {
    }

    /** The whole computer between the two readings. */
    static PerformanceSample performance(RawSample previous, RawSample current) {
        long kernel = current.kernelTime() - previous.kernelTime();
        long user = current.userTime() - previous.userTime();
        long idle = current.idleTime() - previous.idleTime();
        double cpu = kernel + user <= 0 ? 0 : (double) (kernel + user - idle) / (kernel + user);
        List<Double> cores = new ArrayList<>();
        for (int i = 0; i < current.cores().size() && i < previous.cores().size(); i++) {
            long[] now = current.cores().get(i);
            long[] before = previous.cores().get(i);
            long total = (now[1] - before[1]) + (now[2] - before[2]);
            cores.add(total <= 0 ? 0 : 1 - (double) (now[0] - before[0]) / total);
        }
        RawSample.Memory m = current.memory();
        RawSample.Rates r = current.rates();
        int threads = current.processes().stream().mapToInt(RawProcess::threads).sum();
        int handles = m.handles() > 0 ? m.handles() : current.processes().stream().mapToInt(RawProcess::handles).sum();
        return new PerformanceSample(current.at(), cpu, cores, m.total() - m.available(), m.total(), m.cached(),
                m.commitUsed(), m.commitLimit(),
                r.diskRead() < 0 ? -1 : Math.round(r.diskRead()), r.diskWrite() < 0 ? -1 : Math.round(r.diskWrite()),
                r.diskIdle() < 0 ? -1 : 1 - Math.clamp(r.diskIdle(), 0, 100) / 100,
                r.netReceived() < 0 ? -1 : Math.round(r.netReceived()), r.netSent() < 0 ? -1 : Math.round(r.netSent()),
                r.gpu(), current.processes().size() - (hasIdle(current) ? 1 : 0), threads, handles, current.uptime());
    }

    /** Every process but the idle pseudo-process, by pid. */
    static List<ProcessInfo> processes(RawSample previous, RawSample current, long selfPid) {
        double seconds = Math.max(1e-3, (current.nanoTime() - previous.nanoTime()) / 1e9);
        int logical = Math.max(1, current.cores().isEmpty() ? Runtime.getRuntime().availableProcessors()
                : current.cores().size());
        double capacity = seconds * 10_000_000.0 * logical;
        Map<String, RawProcess> before = new HashMap<>();
        for (RawProcess p : previous.processes()) {
            before.put(p.key(), p);
        }
        Map<Long, int[]> socketCounts = new HashMap<>();
        for (NetConnection socket : current.sockets()) {
            int[] counts = socketCounts.computeIfAbsent(socket.pid(), pid -> new int[2]);
            if (socket.listening()) {
                counts[1]++;
            } else if (socket.protocol().equals("TCP")) {
                counts[0]++;
            }
        }
        List<ProcessInfo> out = new ArrayList<>();
        for (RawProcess p : current.processes()) {
            if (p.pid() == 0) {
                continue;
            }
            RawProcess was = before.get(p.key());
            double cpu = was == null ? 0 : Math.max(0, p.cpuTime() - was.cpuTime()) / capacity;
            long read = was == null ? 0 : Math.round(Math.max(0, p.readBytes() - was.readBytes()) / seconds);
            long write = was == null ? 0 : Math.round(Math.max(0, p.writeBytes() - was.writeBytes()) / seconds);
            RawSample.Image image = current.images().getOrDefault(p.key(), RawSample.Image.UNKNOWN);
            int[] sockets = socketCounts.getOrDefault(p.pid(), new int[2]);
            Instant started = p.startedMillis() == 0 ? Instant.EPOCH : Instant.ofEpochMilli(p.startedMillis());
            Double gpu = current.gpuByPid().get(p.pid());
            out.add(new ProcessInfo(p.pid(), p.parentPid(), p.name(), image.description(), image.path(), started, cpu,
                    Duration.ofNanos(p.cpuTime() * 100), p.privateWorkingSet(), p.workingSet(), p.committed(), read,
                    write, gpu == null ? (current.gpuByPid().isEmpty() && current.rates().gpu() < 0 ? -1 : 0) : gpu,
                    p.threads(), p.handles(), p.session(), current.users().getOrDefault(p.key(), ""), sockets[0],
                    sockets[1], p.pid() == selfPid));
        }
        out.sort(Comparator.comparingLong(ProcessInfo::pid));
        return out;
    }

    private static boolean hasIdle(RawSample sample) {
        return sample.processes().stream().anyMatch(p -> p.pid() == 0);
    }
}
