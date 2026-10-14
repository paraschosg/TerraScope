package com.terrascope.model.wifi;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * A coarse, experimental "is something moving near the Wi-Fi" read, from nothing but the signal
 * strength of the connected access point sampled over time. A person moving through the radio path
 * between this computer and its access point disturbs the signal, so its strength jitters more; an
 * empty, still room holds steadier.
 *
 * <p>This is the only kind of radio sensing a normal Wi-Fi adapter allows: it reports a single
 * signal strength, not the per-subcarrier channel state that breathing- or pose-sensing needs. So
 * this tells "steady" from "disturbed" and no more — never who, how many, or anything about a
 * person's body. Not for safety or medical use.
 *
 * <p>The measure is the mean absolute change in dBm between consecutive samples over a short
 * window, which follows movement while ignoring the slow drift of a settling link. Not thread
 * safe; feed it and read it from one thread.
 */
public final class SignalActivity {

    /** Samples older than this fall out of the window. */
    public static final Duration WINDOW = Duration.ofSeconds(30);
    /** Below this mean change (dB) the link counts as quiet. */
    public static final double QUIET_DB = 1.5;
    /** The mean change (dB) that reads as a full disturbance (100). */
    public static final double BUSY_DB = 6.0;
    /** Fewer samples than this cannot say anything yet. */
    public static final int MIN_SAMPLES = 6;

    /** What the recent signal looks like. */
    public enum State {
        UNKNOWN("Warming up"),
        QUIET("Quiet"),
        MOVEMENT("Movement near the Wi-Fi");

        private final String label;

        State(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private record Sample(Instant at, int dbm) {
    }

    private final Deque<Sample> samples = new ArrayDeque<>();
    private final Duration window;
    private final double quietDb;

    public SignalActivity() {
        this(WINDOW, QUIET_DB);
    }

    public SignalActivity(Duration window, double quietDb) {
        this.window = window;
        this.quietDb = quietDb;
    }

    /** Adds a reading and drops any that have aged out of the window. */
    public void add(Instant at, int dbm) {
        samples.addLast(new Sample(at, dbm));
        Instant cutoff = at.minus(window);
        while (!samples.isEmpty() && samples.peekFirst().at().isBefore(cutoff)) {
            samples.removeFirst();
        }
    }

    public void clear() {
        samples.clear();
    }

    public int sampleCount() {
        return samples.size();
    }

    /** The most recent signal strength in dBm, or 0 when there is none yet. */
    public int latestDbm() {
        return samples.isEmpty() ? 0 : samples.peekLast().dbm();
    }

    /** The dBm readings in the window, oldest first — for a chart. */
    public int[] series() {
        int[] out = new int[samples.size()];
        int i = 0;
        for (Sample s : samples) {
            out[i++] = s.dbm();
        }
        return out;
    }

    /** The mean absolute change in dBm between consecutive samples in the window. */
    public double disturbanceDb() {
        if (samples.size() < 2) {
            return 0;
        }
        double sum = 0;
        int previous = Integer.MIN_VALUE;
        for (Sample s : samples) {
            if (previous != Integer.MIN_VALUE) {
                sum += Math.abs(s.dbm() - previous);
            }
            previous = s.dbm();
        }
        return sum / (samples.size() - 1);
    }

    /** 0 (dead steady) to 100 (very disturbed), for a meter. */
    public int disturbanceIndex() {
        double ratio = disturbanceDb() / BUSY_DB;
        return (int) Math.round(Math.clamp(ratio, 0, 1) * 100);
    }

    public State state() {
        if (samples.size() < MIN_SAMPLES) {
            return State.UNKNOWN;
        }
        return disturbanceDb() < quietDb ? State.QUIET : State.MOVEMENT;
    }
}
