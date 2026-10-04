package com.terrascope.ui.scan;

import com.terrascope.model.scan.Finding;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.PortChange;
import com.terrascope.model.scan.ScanDiff;
import com.terrascope.model.scan.ScanProgress;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.service.ScanException;
import com.terrascope.service.ScanJob;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * What the scanner screen knows about one scan: a scan this screen started, one it joined while
 * it ran, or one loaded from the history. Host snapshots replace each other by address; the
 * finished result is authoritative. Holds no JavaFX state; confined to the JavaFX thread by the
 * screen, plain enough to test without a toolkit.
 */
final class ScanSession {

    /** Where the session came from. */
    enum Origin {
        /** Started by this screen; it receives the listener calls. */
        OWN,
        /** Started elsewhere; the screen follows the bus and polls the job. */
        ATTACHED,
        /** A finished scan from the history. */
        STORED
    }

    /** Whether the result can be compared with an earlier scan. */
    enum Compare {
        /** The scan runs, or is finished but not recorded yet. */
        WAITING,
        /** Scan recording is off, so there is no stored scan to compare. */
        NOT_RECORDED,
        /** No earlier finished scan of the same targets and ports. */
        NO_PREVIOUS,
        /** A diff is known. */
        READY
    }

    /** How a device differs from the earlier scan. */
    enum Mark { NONE, ADDED, REMOVED, CHANGED }

    private final ScanRequest request;
    private final Origin origin;
    private final Map<String, Host> hosts = new TreeMap<>(AddressOrder.INSTANCE);
    private final Map<String, Boolean> fresh = new HashMap<>();
    private final Set<String> warnings = new LinkedHashSet<>();
    private String jobId;
    private ScanJob job;
    private ScanProgress progress = ScanProgress.starting();
    private ScanResult result;
    private ScanException failure;
    private long scanId;
    private Compare compare = Compare.WAITING;
    private ScanRecord previous;
    private ScanDiff diff;
    private boolean joinedLate;

    ScanSession(ScanRequest request, Origin origin) {
        this.request = request;
        this.origin = origin;
    }

    /** A session over a stored result. */
    static ScanSession stored(ScanResult result, long scanId) {
        ScanSession session = new ScanSession(result.request(), Origin.STORED);
        session.jobId = result.jobId();
        session.scanId = scanId;
        session.finish(result);
        return session;
    }

    ScanRequest request() {
        return request;
    }

    Origin origin() {
        return origin;
    }

    String jobId() {
        return jobId;
    }

    void setJobId(String id) {
        this.jobId = id;
    }

    ScanJob job() {
        return job;
    }

    void setJob(ScanJob job) {
        this.job = job;
        this.jobId = job.id();
    }

    boolean running() {
        return result == null;
    }

    ScanProgress progress() {
        return progress;
    }

    /** Takes a progress snapshot; ignores it once finished or when it would go backwards. */
    void progress(ScanProgress next) {
        if (result == null && next != null && next.fraction() >= progress.fraction()) {
            progress = next;
        } else if (result == null && next != null) {
            progress = new ScanProgress(next.phase(), progress.fraction(), next.probesDone(), next.probesTotal(),
                    next.hostsUp(), next.hostsTotal(), next.openPorts(), next.elapsed(), next.remaining(), next.message());
        }
    }

    /**
     * Takes a host snapshot, replacing an earlier one with the same address.
     *
     * @return true when the address is new to this session
     */
    boolean host(Host host) {
        if (result != null) {
            return false;
        }
        return hosts.put(host.address(), host) == null;
    }

    /** Hosts in address order. */
    List<Host> hosts() {
        return List.copyOf(hosts.values());
    }

    Optional<Host> host(String address) {
        if (address == null) {
            return Optional.empty();
        }
        Host live = hosts.get(address);
        if (live != null) {
            return Optional.of(live);
        }
        if (diff != null) {
            return diff.goneHosts().stream().filter(h -> h.address().equals(address)).findFirst();
        }
        return Optional.empty();
    }

    int hostCount() {
        return hosts.size();
    }

    /** Null until known. */
    Boolean fresh(String address) {
        return fresh.get(address);
    }

    boolean isFresh(String address) {
        return Boolean.TRUE.equals(fresh.get(address));
    }

    void setFresh(String address, boolean value) {
        fresh.put(address, value);
    }

    int freshCount() {
        return (int) hosts.keySet().stream().filter(this::isFresh).count();
    }

    /** @return true when the warning was not known yet */
    boolean warning(String message) {
        return message != null && !message.isBlank() && warnings.add(message.strip());
    }

    List<String> warnings() {
        return List.copyOf(warnings);
    }

    void fail(ScanException problem) {
        this.failure = problem;
    }

    ScanException failure() {
        return failure;
    }

    /** The finished result replaces every snapshot. A second call is ignored. */
    boolean finish(ScanResult finished) {
        if (result != null) {
            return false;
        }
        result = finished;
        hosts.clear();
        for (Host host : finished.hosts()) {
            hosts.put(host.address(), host);
        }
        return true;
    }

    ScanResult result() {
        return result;
    }

    ScanState state() {
        return result == null ? ScanState.RUNNING : result.state();
    }

    List<Finding> findings(String address) {
        if (result == null) {
            return List.of();
        }
        return result.findings().stream().filter(f -> address.equals(f.hostAddress())).toList();
    }

    long scanId() {
        return scanId;
    }

    void setScanId(long id) {
        this.scanId = id;
    }

    boolean joinedLate() {
        return joinedLate;
    }

    void setJoinedLate(boolean value) {
        this.joinedLate = value;
    }

    // Comparison -----------------------------------------------------------------------------------

    Compare compare() {
        return compare;
    }

    void setCompare(Compare state) {
        this.compare = state;
        if (state != Compare.READY) {
            diff = null;
            previous = null;
        }
    }

    void compared(ScanRecord earlier, ScanDiff changes) {
        this.previous = earlier;
        this.diff = changes;
        this.compare = Compare.READY;
    }

    ScanRecord previous() {
        return previous;
    }

    ScanDiff diff() {
        return diff;
    }

    Mark mark(String address) {
        if (diff == null) {
            return Mark.NONE;
        }
        if (diff.newHosts().stream().anyMatch(h -> h.address().equals(address))) {
            return Mark.ADDED;
        }
        if (diff.goneHosts().stream().anyMatch(h -> h.address().equals(address))) {
            return Mark.REMOVED;
        }
        return diff.portChanges().stream().anyMatch(c -> c.hostAddress().equals(address)) ? Mark.CHANGED : Mark.NONE;
    }

    List<PortChange> changes(String address) {
        if (diff == null) {
            return List.of();
        }
        return diff.portChanges().stream().filter(c -> c.hostAddress().equals(address)).toList();
    }

    /** Changes counted for the tab: the device itself when added or gone, plus its port changes. */
    int changeCount(String address) {
        Mark mark = mark(address);
        int own = mark == Mark.ADDED || mark == Mark.REMOVED ? 1 : 0;
        return own + changes(address).size();
    }

    /** Addresses the list shows: every host, plus the gone ones while comparing. */
    List<String> addresses(boolean comparing) {
        List<String> out = new ArrayList<>(hosts.keySet());
        if (comparing && diff != null) {
            for (Host gone : diff.goneHosts()) {
                if (!hosts.containsKey(gone.address())) {
                    out.add(gone.address());
                }
            }
            out.sort(AddressOrder.INSTANCE);
        }
        return out;
    }
}
