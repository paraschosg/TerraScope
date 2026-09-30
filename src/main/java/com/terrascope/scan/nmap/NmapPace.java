package com.terrascope.scan.nmap;

import com.terrascope.model.scan.ScanTiming;

import java.time.Duration;

/**
 * What a {@link ScanTiming} means for nmap.
 *
 * <pre>
 *             template   retries   packets per second   hosts scanned together
 *   POLITE    -T3        2         150                  8
 *   NORMAL    -T3        2         500                  16
 *   FAST      -T4        1         2000                 32
 * </pre>
 * The rate is nmap's limit for the whole scan, not per host. Small host groups make nmap report
 * hosts earlier.
 *
 * @param template     nmap's timing template
 * @param maxRetries   retransmissions of a probe that stayed unanswered
 * @param maxRate      packets per second, all hosts together
 * @param maxHostGroup hosts nmap scans at the same time
 */
public record NmapPace(String template, int maxRetries, int maxRate, int maxHostGroup) {

    private static final Duration SHORTEST_HOST_TIMEOUT = Duration.ofMinutes(10);
    private static final Duration LONGEST_HOST_TIMEOUT = Duration.ofHours(12);

    public static NmapPace of(ScanTiming timing) {
        return switch (timing) {
            case POLITE -> new NmapPace("-T3", 2, 150, 8);
            case NORMAL -> new NmapPace("-T3", 2, 500, 16);
            case FAST -> new NmapPace("-T4", 1, 2_000, 32);
        };
    }

    /**
     * How long nmap may spend on one host before it gives up on it: twice the time a group of
     * hosts needs when every port stays silent and is retried, but at least ten minutes. nmap
     * must never drop a host merely because it is pacing itself.
     */
    public Duration hostTimeout(int portsPerHost) {
        long probes = (long) portsPerHost * (maxRetries + 1) * maxHostGroup;
        Duration needed = Duration.ofSeconds(2 * probes / maxRate);
        if (needed.compareTo(SHORTEST_HOST_TIMEOUT) < 0) {
            return SHORTEST_HOST_TIMEOUT;
        }
        return needed.compareTo(LONGEST_HOST_TIMEOUT) > 0 ? LONGEST_HOST_TIMEOUT : needed;
    }
}
