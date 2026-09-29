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

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * The facts announced on the {@link EventBus}. Events are immutable. High-volume data (packets)
 * never travels as events; {@link TrafficTick} is the aggregated exception, at most 10 per second.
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

    public record CaptureStarted(String sessionId, String sourceName, CaptureOptions options, Instant at)
            implements AppEvent {
    }

    /** Traffic since the previous tick of a running live capture, grouped by address pair. */
    public record TrafficTick(String sessionId, Instant at, List<FlowSample> flows) implements AppEvent {
        public TrafficTick {
            flows = List.copyOf(flows);
        }
    }

    public record CaptureStopped(String sessionId, CaptureSummary summary) implements AppEvent {
    }

    // Terminal ---------------------------------------------------------------------------------

    public record TerminalOpened(String terminalId, Instant at) implements AppEvent {
    }

    /** A command line was submitted. Only stored when the user turned that setting on. */
    public record TerminalCommand(String terminalId, String commandLine, Instant at) implements AppEvent {
    }

    public record TerminalClosed(String terminalId, Instant at, int commandCount) implements AppEvent {
    }

    // Usage ------------------------------------------------------------------------------------

    public record ViewShown(String viewId, Instant at) implements AppEvent {
    }

    public record ViewHidden(String viewId, Instant at, Duration shownFor) implements AppEvent {
    }

    // Records ----------------------------------------------------------------------------------

    public record DeviceFirstSeen(Device device) implements AppEvent {
    }

    /** Stored data changed; screens showing that kind of record should reload. */
    public record RecordsChanged(RecordKind kind) implements AppEvent {
    }

    public enum RecordKind { SCANS, CAPTURES, DEVICES, ACTIVITY, ALL }
}
