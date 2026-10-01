package com.terrascope.scan.nmap;

import com.terrascope.model.scan.Host;

import java.time.Instant;

/** What nmap's XML output tells while nmap is still running, in document order. */
public sealed interface NmapEvent {

    /** The opening {@code <nmaprun>} tag. */
    record RunStarted(String scanner, String version, String xmlOutputVersion, String arguments, Instant start)
            implements NmapEvent {
    }

    /** {@code <scaninfo>}: one per scan type. */
    record ScanInfo(String type, String protocol, int portCount, String ports) implements NmapEvent {
    }

    /** {@code <taskbegin>}. Only written when nmap runs with {@code -v}. */
    record TaskBegin(String task, Instant time, String extraInfo) implements NmapEvent {
    }

    /**
     * {@code <taskprogress>}, written at every {@code --stats-every} interval.
     *
     * @param percent          0..100 of this task, not of the run
     * @param remainingSeconds -1 when nmap did not say
     */
    record TaskProgress(String task, Instant time, double percent, long remainingSeconds) implements NmapEvent {
    }

    /** {@code <taskend>}. Only written when nmap runs with {@code -v}. */
    record TaskEnd(String task, Instant time, String extraInfo) implements NmapEvent {
    }

    /** {@code <hosthint>}: early notice that a host is up, before its ports are scanned. */
    record HostHint(Host host) implements NmapEvent {
    }

    /** {@code </host>}: everything nmap found out about one host. */
    record HostResult(Host host) implements NmapEvent {
    }

    /**
     * {@code <runstats>}: nmap finished, successfully or with an error.
     *
     * @param exit         "success" or "error"
     * @param errorMessage what nmap said went wrong, or null
     */
    record RunFinished(Instant time, double elapsedSeconds, String summary, String exit, String errorMessage,
                       int hostsUp, int hostsDown, int hostsTotal) implements NmapEvent {

        public boolean failed() {
            return "error".equals(exit);
        }
    }

    /**
     * The output ended before {@code </nmaprun>}: nmap was ended, crashed or wrote nothing.
     * Everything delivered before this event is still valid.
     *
     * @param sawRunStart false when not even the opening tag arrived
     */
    record Truncated(String reason, boolean sawRunStart) implements NmapEvent {
    }
}
