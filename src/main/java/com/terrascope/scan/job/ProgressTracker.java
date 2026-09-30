package com.terrascope.scan.job;

import com.terrascope.model.scan.ScanPhase;
import com.terrascope.model.scan.ScanProgress;

import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * Where a job stands. Thread-safe. The fraction of the whole job never decreases, whatever an
 * engine reports.
 */
final class ProgressTracker {

    /** Below this fraction the time that is left is not extrapolated: too little has been seen. */
    private static final double EARLIEST_EXTRAPOLATION = 0.05;

    private final long hostsTotal;
    private final LongSupplier nanoClock;
    private final long startedNanos;

    private ScanPhase phase = ScanPhase.PREPARING;
    private double phaseStart;
    private double phaseEnd;
    private long probesDone;
    private long probesTotal;
    private double fraction;
    private int hostsUp;
    private int openPorts;
    private String message = "";
    private Duration frozenElapsed;

    /** @param nanoClock monotonic time in nanoseconds */
    ProgressTracker(long hostsTotal, LongSupplier nanoClock) {
        this.hostsTotal = hostsTotal;
        this.nanoClock = nanoClock;
        this.startedNanos = nanoClock.getAsLong();
    }

    synchronized void enter(ScanPhase newPhase, double fromFraction, double toFraction, long total, String text) {
        phase = newPhase;
        phaseStart = Math.clamp(fromFraction, 0.0, 1.0);
        phaseEnd = Math.clamp(toFraction, phaseStart, 1.0);
        probesDone = 0;
        probesTotal = Math.max(0, total);
        message = text == null ? "" : text;
        raiseTo(phaseStart);
    }

    synchronized void probesDone(long count) {
        probesDone = probesTotal > 0 ? Math.min(probesTotal, probesDone + count) : probesDone + count;
        if (probesTotal > 0) {
            raiseTo(phaseStart + (phaseEnd - phaseStart) * probesDone / probesTotal);
        }
    }

    synchronized void advanceTo(double phaseFraction) {
        raiseTo(phaseStart + (phaseEnd - phaseStart) * Math.clamp(phaseFraction, 0.0, 1.0));
    }

    synchronized void found(int hostsUpNow, int openPortsNow) {
        hostsUp = hostsUpNow;
        openPorts = openPortsNow;
    }

    /** Stops the clock. A job that ran to its end stands at 1. */
    synchronized void end(boolean ranToItsEnd, String text) {
        frozenElapsed = elapsed();
        message = text;
        if (ranToItsEnd) {
            phase = ScanPhase.FINISHING;
            probesDone = 0;
            probesTotal = 0;
            fraction = 1.0;
        }
    }

    synchronized ScanProgress snapshot() {
        Duration elapsed = elapsed();
        boolean running = frozenElapsed == null;
        Duration remaining = running && fraction >= EARLIEST_EXTRAPOLATION && fraction < 1.0
                ? Duration.ofMillis((long) (elapsed.toMillis() * (1.0 - fraction) / fraction))
                : null;
        return new ScanProgress(phase, fraction, probesDone, probesTotal, hostsUp, hostsTotal, openPorts, elapsed,
                remaining, message);
    }

    private void raiseTo(double value) {
        fraction = Math.max(fraction, Math.min(value, 1.0));
    }

    private Duration elapsed() {
        return frozenElapsed != null ? frozenElapsed : Duration.ofNanos(nanoClock.getAsLong() - startedNanos);
    }
}
