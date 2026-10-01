package com.terrascope.scan.builtin;

import com.terrascope.model.scan.ScanTiming;

import java.time.Duration;

/**
 * What a {@link ScanTiming} means for the built-in engine.
 *
 * <pre>
 *                                              POLITE    NORMAL    FAST
 *   wait for a connection                      2500 ms   1500 ms   800 ms
 *   second attempt at a silent port            1         1         0
 *   connections open at once, all devices      48        128       512
 *   connections open at once, one device       6         24        96
 *   new connections per second, all devices    150       500       2000
 *   new connections per second, one device     50        200       no limit
 *   addresses looked for at once               32        64        128
 *   wait for a ping reply                      1000 ms   800 ms    500 ms
 *   wait for an answer to a TCP ping           1500 ms   1000 ms   600 ms
 *   services asked at once, all devices        4         8         16
 *   services asked at once, one device         2         3         4
 * </pre>
 * POLITE is the default. A device sees at most six connections of the scan at any moment and at
 * most fifty new ones per second, which embedded devices with small connection tables survive.
 * Its wait of 2.5 seconds is long enough to tell a refused connection from a silent port on
 * Windows (see {@link ConnectOutcome}); the shorter waits of NORMAL and FAST are not.
 *
 * @param connectionsPerSecondPerHost 0 for no limit
 */
public record ScanPace(
        int connectTimeoutMillis,
        int retries,
        int maxConnections,
        int maxConnectionsPerHost,
        int connectionsPerSecond,
        int connectionsPerSecondPerHost,
        int discoveryConcurrency,
        int echoTimeoutMillis,
        int tcpPingTimeoutMillis,
        int serviceProbes,
        int serviceProbesPerHost) {

    /** Addresses of a range that are assumed to answer, as one in this many, when estimating. */
    static final int ASSUMED_ANSWERING_ONE_IN = 8;
    /** Open ports a device is assumed to have, when estimating service detection. */
    static final int ASSUMED_OPEN_PORTS = 4;

    private static final Duration SERVICE_PROBE_WORST_CASE = Duration.ofSeconds(8);
    private static final Duration FIXED_OVERHEAD = Duration.ofSeconds(5);

    public static ScanPace of(ScanTiming timing) {
        return switch (timing) {
            case POLITE -> new ScanPace(2_500, 1, 48, 6, 150, 50, 32, 1_000, 1_500, 4, 2);
            case NORMAL -> new ScanPace(1_500, 1, 128, 24, 500, 200, 64, 800, 1_000, 8, 3);
            case FAST -> new ScanPace(800, 0, 512, 96, 2_000, 0, 128, 500, 600, 16, 4);
        };
    }

    /** Addresses assumed to answer among {@code addresses}: all of them when nobody checks first. */
    public static long assumedAnswering(long addresses, boolean discoverHosts) {
        if (!discoverHosts) {
            return addresses;
        }
        return Math.clamp((addresses + ASSUMED_ANSWERING_ONE_IN - 1) / ASSUMED_ANSWERING_ONE_IN, 1, addresses);
    }

    /**
     * A rough upper estimate of how long a scan takes. Discovery is counted as if no address
     * answered. One address in eight is assumed to be a device, and every probed port of it to
     * stay silent until the wait is over, second attempt included; devices that refuse quickly
     * are done sooner, never later than the pace allows.
     */
    public Duration estimate(long addresses, int portsPerHost, boolean discoverHosts, boolean detectServices) {
        Duration total = FIXED_OVERHEAD;
        if (discoverHosts) {
            long rounds = (addresses + discoveryConcurrency - 1) / discoveryConcurrency;
            total = total.plusMillis(rounds * (echoTimeoutMillis + tcpPingTimeoutMillis));
        }
        long devices = assumedAnswering(addresses, discoverHosts);
        if (portsPerHost > 0) {
            long probes = devices * portsPerHost;
            long atOnce = Math.min(maxConnections, devices * maxConnectionsPerHost);
            long silentMillis = probes * connectTimeoutMillis * (retries + 1) / atOnce;
            long pacedMillis = probes * 1_000 / Math.min(connectionsPerSecond,
                    connectionsPerSecondPerHost == 0 ? Long.MAX_VALUE : devices * connectionsPerSecondPerHost);
            total = total.plusMillis(Math.max(silentMillis, pacedMillis));
            if (detectServices) {
                long services = devices * ASSUMED_OPEN_PORTS;
                long askedAtOnce = Math.min(serviceProbes, devices * serviceProbesPerHost);
                total = total.plus(SERVICE_PROBE_WORST_CASE.multipliedBy(services).dividedBy(askedAtOnce));
            }
        }
        return Duration.ofSeconds(total.plusMillis(999).toSeconds());
    }
}
