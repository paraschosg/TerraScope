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

    private static final long FIXED_OVERHEAD_SECONDS = 5;
    private static final long DISCOVERY_PROBES = 4;
    private static final long ASSUMED_ANSWERING_ONE_IN = 8;
    private static final long ASSUMED_OPEN_PORTS = 4;
    private static final long SERVICE_WORST_CASE_SECONDS = 8;
    private static final long SERVICES_AT_ONCE = 16;
    private static final long OS_DETECTION_SECONDS = 20;

    public static NmapPace of(ScanTiming timing) {
        return switch (timing) {
            case POLITE -> new NmapPace("-T3", 2, 150, 8);
            case NORMAL -> new NmapPace("-T3", 2, 500, 16);
            case FAST -> new NmapPace("-T4", 1, 2_000, 32);
        };
    }

    /**
     * A rough upper estimate of how long nmap takes, built like the built-in engine's: one
     * address in eight is assumed to be a device (every address when discovery is off), every
     * probe of it to go unanswered and be retried, at the packet rate of the pace. Discovery
     * sends about four probes per address; each identified service may take eight seconds, a
     * sixteenth of them at a time; OS detection costs twenty seconds per host group.
     */
    public Duration estimate(long addresses, int portsPerHost, boolean discoverHosts, boolean detectServices,
                             boolean detectOs) {
        long seconds = FIXED_OVERHEAD_SECONDS;
        long devices = addresses;
        if (discoverHosts) {
            seconds += ceilDiv(addresses * DISCOVERY_PROBES, maxRate);
            devices = Math.clamp(ceilDiv(addresses, ASSUMED_ANSWERING_ONE_IN), 1, addresses);
        }
        if (portsPerHost > 0) {
            seconds += ceilDiv(devices * portsPerHost * (maxRetries + 1), maxRate);
            long services = devices * ASSUMED_OPEN_PORTS;
            if (detectServices) {
                seconds += ceilDiv(services * SERVICE_WORST_CASE_SECONDS, Math.min(services, SERVICES_AT_ONCE));
            }
            if (detectOs) {
                seconds += ceilDiv(devices, maxHostGroup) * OS_DETECTION_SECONDS;
            }
        }
        return Duration.ofSeconds(seconds);
    }

    private static long ceilDiv(long dividend, long divisor) {
        return (dividend + divisor - 1) / divisor;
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
