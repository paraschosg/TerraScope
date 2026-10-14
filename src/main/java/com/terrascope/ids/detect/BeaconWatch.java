package com.terrascope.ids.detect;

import com.terrascope.ids.packet.Packet;
import com.terrascope.model.ids.IdsAlert.Severity;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;

/**
 * Beaconing: a device opening connections to the same internet address and port at a very regular
 * interval, the way malware checks in with its controller. Update checks and sync do this too, so
 * it is reported as low severity, with the interval and count as evidence.
 */
public final class BeaconWatch implements Watcher {

    public static final long SID_BEACON = 9_000_030;
    static final int MIN_CONNECTIONS = 8;
    static final double MAX_VARIATION = 0.15;
    static final long MIN_INTERVAL_NANOS = 10L * 1_000_000_000L;
    static final long MAX_INTERVAL_NANOS = 3_600L * 1_000_000_000L;

    private final Map<String, Deque<Long>> starts = ArpWatch.bounded(20_000);

    @Override
    public String id() {
        return "beaconing";
    }

    @Override
    public String name() {
        return "Beaconing";
    }

    @Override
    public String description() {
        return "Notices a device calling the same internet address at a very regular interval, as malware does when "
                + "it checks in. Update checks do it too, so these are low severity.";
    }

    @Override
    public void inspect(Packet p, Context context, Sink sink) {
        if (!(p.tcp() && p.flag(Packet.SYN) && !p.flag(Packet.ACK)) || p.source == null
                || !Watcher.Context.privateAddress(p.source) || Watcher.Context.privateAddress(p.destination)) {
            return;
        }
        String key = p.source + ">" + p.destination + ":" + p.destinationPort;
        Deque<Long> times = starts.computeIfAbsent(key, k -> new ArrayDeque<>());
        if (!times.isEmpty() && p.timeNanos - times.peekLast() < 2_000_000_000L) {
            return; // A retry or a parallel connection, not a new check-in.
        }
        times.add(p.timeNanos);
        while (times.size() > 20) {
            times.pollFirst();
        }
        if (times.size() < MIN_CONNECTIONS) {
            return;
        }
        Long[] t = times.toArray(Long[]::new);
        double sum = 0;
        for (int i = 1; i < t.length; i++) {
            sum += t[i] - t[i - 1];
        }
        double mean = sum / (t.length - 1);
        double squares = 0;
        for (int i = 1; i < t.length; i++) {
            double d = (t[i] - t[i - 1]) - mean;
            squares += d * d;
        }
        double deviation = Math.sqrt(squares / (t.length - 1));
        if (mean < MIN_INTERVAL_NANOS || mean > MAX_INTERVAL_NANOS || deviation / mean > MAX_VARIATION) {
            return;
        }
        long seconds = Math.round(mean / 1e9);
        sink.raise(new Finding(id(), SID_BEACON, key,
                p.source + " calls " + p.destination + " every " + interval(seconds), "Possible command and control",
                Severity.LOW, "TCP", p.source, -1, p.destination, p.destinationPort, p.timeNanos,
                t.length + " connections to " + p.destination + ":" + p.destinationPort + ", " + interval(seconds)
                        + " apart (varying by " + Math.round(100 * deviation / mean) + " %).",
                MIN_CONNECTIONS + " or more connections to one address and port at a steady interval between 10 seconds "
                        + "and an hour.",
                "Often an update check or sync. If you do not recognise " + p.destination + ", see which program it is in "
                        + "Processes (Network column) and check its signature."));
    }

    private static String interval(long seconds) {
        if (seconds < 120) {
            return seconds + " seconds";
        }
        return Math.round(seconds / 60.0) + " minutes";
    }
}
