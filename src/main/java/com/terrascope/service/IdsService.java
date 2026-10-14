package com.terrascope.service;

import com.terrascope.model.Availability;
import com.terrascope.model.capture.CaptureInterface;
import com.terrascope.model.ids.Detector;
import com.terrascope.model.ids.IdsAlert;
import com.terrascope.model.ids.IdsStats;
import com.terrascope.model.ids.RuleSet;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * A home intrusion detection system: inspects traffic on an adapter (or a capture file) with
 * Suricata-compatible rules and behavioural detectors, and raises alerts. It only listens; it never
 * blocks, changes or sends traffic. Alerts live for the session (export them to keep them).
 *
 * <p>Thread-safe. Every method may block and belongs off the JavaFX thread.
 */
public interface IdsService {

    /** Whether live watching is possible (needs Npcap); capture files can be analysed regardless. */
    Availability availability();

    List<CaptureInterface> interfaces() throws IdsException;

    /**
     * Starts watching an adapter until {@link Session#stop}; one session at a time. Keeps running
     * when the screen is left. Long sessions roll over to fresh capture buffers by themselves.
     */
    Session watch(String interfaceId, Listener listener) throws IdsException;

    /** Inspects a .pcap or .pcapng file from start to end. */
    Session analyze(Path file, Listener listener) throws IdsException;

    /** The running or most recent session. */
    Optional<Session> current();

    List<RuleSet> ruleSets();

    /**
     * Copies a Suricata rules file into TerraScope's rules folder and loads what it can.
     *
     * @return the new set, with the rules it skipped and why
     */
    RuleSet importRules(Path file) throws IdsException;

    void setRuleSetEnabled(String id, boolean enabled) throws IdsException;

    /** Removes an imported set (the built-in set cannot be removed). */
    void removeRuleSet(String id) throws IdsException;

    List<Detector> detectors();

    void setDetectorEnabled(String id, boolean enabled);

    /** Alerts of this signature id are no longer raised until TerraScope restarts or it is unmuted. */
    void mute(long sid, boolean muted);

    boolean muted(long sid);

    /** Receives alerts and statistics on a background thread. */
    interface Listener {
        /** A new alert, or a known one seen again (same key, higher count). */
        void alert(IdsAlert alert);

        /** About once a second. */
        default void stats(IdsStats stats) {
        }

        /** The session ended: stopped, file finished, or the adapter failed ({@code problem} not null). */
        default void stopped(IdsException problem) {
        }
    }

    /** One run of the detection. */
    interface Session {
        IdsStats stats();

        /** Every alert so far, newest first. */
        List<IdsAlert> alerts();

        boolean running();

        /** Stops inspecting; the alerts stay. Idempotent. */
        void stop();
    }

    /** A service for a context without intrusion detection. */
    static IdsService absent() {
        return new IdsService() {
            private static final Availability NONE = Availability.missing("Intrusion detection is not part of this setup",
                    "TerraScope was started without intrusion detection.", "Restart TerraScope.");

            private IdsException none() {
                return new IdsException(IdsException.Kind.NOT_AVAILABLE, NONE.reason(), NONE.advice());
            }

            public Availability availability() {
                return NONE;
            }

            public List<CaptureInterface> interfaces() throws IdsException {
                throw none();
            }

            public Session watch(String interfaceId, Listener listener) throws IdsException {
                throw none();
            }

            public Session analyze(Path file, Listener listener) throws IdsException {
                throw none();
            }

            public Optional<Session> current() {
                return Optional.empty();
            }

            public List<RuleSet> ruleSets() {
                return List.of();
            }

            public RuleSet importRules(Path file) throws IdsException {
                throw none();
            }

            public void setRuleSetEnabled(String id, boolean enabled) throws IdsException {
                throw none();
            }

            public void removeRuleSet(String id) throws IdsException {
                throw none();
            }

            public List<Detector> detectors() {
                return List.of();
            }

            public void setDetectorEnabled(String id, boolean enabled) {
            }

            public void mute(long sid, boolean muted) {
            }

            public boolean muted(long sid) {
                return false;
            }
        };
    }
}
