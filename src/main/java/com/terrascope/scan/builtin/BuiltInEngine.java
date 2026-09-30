package com.terrascope.scan.builtin;

import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.scan.data.ReferenceData;
import com.terrascope.scan.job.ScanEngine;
import com.terrascope.scan.job.ScanRun;
import com.terrascope.scan.names.ReverseDns;
import com.terrascope.scan.net.LocalNetwork;
import com.terrascope.scan.os.TtlReader;

import java.time.Clock;
import java.util.Locale;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

/**
 * TerraScope's own engine. Pure Java, needs nothing installed and no administrator rights.
 *
 * <p>A scan goes through these steps, each only for what the request asks:
 * <ol>
 *   <li>read this computer's network settings, to know its own addresses and its gateway;</li>
 *   <li>look for devices: a ping, then connection attempts to a few ports, then the operating
 *       system's neighbour table, which also finds devices that answer neither;</li>
 *   <li>scan the ports of the devices found by connecting to them, at the pace of the
 *       {@link ScanPace};</li>
 *   <li>ask the open ports what they are, by listening and by light requests;</li>
 *   <li>look up names, guess the operating system from what was seen, and report.</li>
 * </ol>
 * It never attempts a login, never sends anything that changes a device, and treats a device
 * that stays silent as unknown, never as absent.
 */
public final class BuiltInEngine implements ScanEngine {

    public static final String VERSION = "TerraScope 0.1.0";

    private final LocalNetwork network;
    private final Supplier<ReferenceData> referenceData;
    private final ReverseDns reverseDns;
    private final Reachability reachability;
    private final TtlReader ttlReader;
    private final Clock clock;
    private final boolean lateRefusals;

    /**
     * @param referenceData supplies port names and MAC vendors; must not block
     * @param lateRefusals  true on Windows; see {@link ConnectOutcome}
     */
    public BuiltInEngine(LocalNetwork network, Supplier<ReferenceData> referenceData, ReverseDns reverseDns,
                         Reachability reachability, TtlReader ttlReader, Clock clock, boolean lateRefusals) {
        this.network = network;
        this.referenceData = referenceData;
        this.reverseDns = reverseDns;
        this.reachability = reachability;
        this.ttlReader = ttlReader;
        this.clock = clock;
        this.lateRefusals = lateRefusals;
    }

    /** Whether this computer runs Windows, where a refused connection is reported late. */
    public static boolean onWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows");
    }

    @Override
    public ScanEngineKind kind() {
        return ScanEngineKind.BUILT_IN;
    }

    @Override
    public String version() {
        return VERSION;
    }

    /** A job that is cancelled before or while its helpers start ends quietly: its threads are already stopped. */
    @Override
    public void run(ScanRun run) throws InterruptedException {
        try {
            new BuiltInScan(run, network, referenceData.get(), reverseDns, reachability, ttlReader, clock, lateRefusals)
                    .execute();
        } catch (RejectedExecutionException stopped) {
            if (!run.cancelled()) {
                throw stopped;
            }
        }
    }
}
