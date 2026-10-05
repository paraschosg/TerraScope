package com.terrascope.core;

import com.terrascope.model.account.Session;
import com.terrascope.model.account.UserAccount;
import com.terrascope.model.account.UserSettings;
import com.terrascope.model.capture.CaptureOptions;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.capture.FlowSample;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.web.WebFinding;
import com.terrascope.model.wifi.WifiSurvey;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * The facts announced on the {@link EventBus}. Events are immutable. High-volume data (packets)
 * never travels as events; {@link TrafficTick} is the aggregated exception, at most 10 per second.
 *
 * <p>Events carry no account: the recorder binds every job, session, terminal and view to the
 * account that was signed in when its first event arrived, by following {@link SignedIn} and
 * {@link SignedOut} on the bus.
 */
public final class Events {

    private Events() {
    }

    public sealed interface AppEvent {
    }

    // Accounts ---------------------------------------------------------------------------------

    public record SignedIn(Session session) implements AppEvent {
    }

    public record SignedOut(UserAccount user) implements AppEvent {
    }

    /**
     * Display name or acknowledgement of the signed-in account changed.
     * {@code AccountService.current()} already returns a session with this user.
     */
    public record AccountUpdated(UserAccount user) implements AppEvent {
    }

    public record SettingsChanged(UserSettings settings) implements AppEvent {
    }

    // Scanning ---------------------------------------------------------------------------------

    public record ScanStarted(String jobId, ScanRequest request, Instant at) implements AppEvent {
    }

    /** Published once per host per job, the first time the host is known to be up. */
    public record HostDiscovered(String jobId, Host host) implements AppEvent {
    }

    /** Published for every job that was started, whether it completed, was cancelled or failed. */
    public record ScanFinished(String jobId, ScanResult result) implements AppEvent {
    }

    /** The recorder stored the scan; {@code scanId} is its id in the history. */
    public record ScanRecorded(String jobId, long scanId) implements AppEvent {
    }

    // Capture ----------------------------------------------------------------------------------

    /**
     * Published for every session, live or opened file, before its first packet.
     *
     * @param options null for an opened file; that is how subscribers tell the two apart
     */
    public record CaptureStarted(String sessionId, String sourceName, CaptureOptions options, Instant at)
            implements AppEvent {
    }

    /**
     * Traffic since the previous tick of a running live capture, grouped by address pair.
     * Never published for an opened file.
     */
    public record TrafficTick(String sessionId, Instant at, List<FlowSample> flows) implements AppEvent {
        public TrafficTick {
            flows = List.copyOf(flows);
        }
    }

    /** Published for every session when packets stop arriving (or the file has been read). */
    public record CaptureStopped(String sessionId, CaptureSummary summary) implements AppEvent {
    }

    /**
     * The packets of a session were written to a file. May arrive before or after
     * {@link CaptureStopped}. The recorder stores the path with the session's summary.
     */
    public record CaptureSaved(String sessionId, Path file, int packets, Instant at) implements AppEvent {
    }

    // Terminal ---------------------------------------------------------------------------------

    public record TerminalOpened(String terminalId, Instant at) implements AppEvent {
    }

    /** A command line was submitted. Only stored when the user turned that setting on. */
    public record TerminalCommand(String terminalId, String commandLine, Instant at) implements AppEvent {
    }

    public record TerminalClosed(String terminalId, Instant at, int commandCount) implements AppEvent {
    }

    // Nearby networks --------------------------------------------------------------------------

    /**
     * A passive Wi-Fi survey was taken. Published by the {@code WirelessService} for every
     * survey, whether the user asked for it or the screen refreshed it by itself.
     */
    public record WifiSurveyed(WifiSurvey survey) implements AppEvent {
    }

    // Web review -------------------------------------------------------------------------------

    /** The intercepting proxy began listening on {@code host:port}. */
    public record ProxyStarted(String host, int port, Instant at) implements AppEvent {
    }

    /** The intercepting proxy stopped. */
    public record ProxyStopped(Instant at) implements AppEvent {
    }

    /** A web review (proxy session or spider run) started against the named origins. */
    public record WebReviewStarted(String jobId, List<String> origins, boolean spider, Instant at)
            implements AppEvent {
        public WebReviewStarted {
            origins = List.copyOf(origins);
        }
    }

    /**
     * A web review finished (a spider run ended, or a proxy session stopped). The recorder stores
     * the session and its findings when {@code recordWebScans} is on. The findings carry only
     * redacted evidence.
     *
     * @param exchanges count of in-scope exchanges observed
     * @param findings  the findings reported, with redacted evidence
     */
    public record WebReviewFinished(String jobId, List<String> origins, boolean spider, int exchanges,
                                    List<WebFinding> findings, Instant at) implements AppEvent {
        public WebReviewFinished {
            origins = List.copyOf(origins);
            findings = List.copyOf(findings);
        }
    }

    // Usage ------------------------------------------------------------------------------------

    public record ViewShown(String viewId, Instant at) implements AppEvent {
    }

    public record ViewHidden(String viewId, Instant at, Duration shownFor) implements AppEvent {
    }

    /**
     * A toast was shown; published by the shell so that it also reaches Recent activity.
     *
     * @param level  "info" | "success" | "warning" | "error"
     * @param advice may be empty
     */
    public record Notified(String level, String message, String advice, Instant at) implements AppEvent {
    }

    // Records ----------------------------------------------------------------------------------

    /** Published by the recorder while it stores a finished scan, before {@link ScanRecorded}. */
    public record DeviceFirstSeen(Device device) implements AppEvent {
    }

    /**
     * Stored data changed; screens showing that kind of record should reload. The recorder
     * publishes SCANS and DEVICES after storing a scan, CAPTURES after storing or updating a
     * capture summary, WIFI after storing a Wi-Fi survey, and ACTIVITY after every activity
     * entry. Deleting publishes the kind that was deleted; deleting all recorded data publishes ALL.
     */
    public record RecordsChanged(RecordKind kind) implements AppEvent {
    }

    public enum RecordKind { SCANS, CAPTURES, DEVICES, WIFI, WEB_REVIEWS, ACTIVITY, ALL }
}
