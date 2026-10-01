package com.terrascope.scan.nmap;

import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanPhase;
import com.terrascope.model.scan.ScanPlan;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.scan.data.ReferenceData;
import com.terrascope.scan.job.PreparedScan;
import com.terrascope.scan.job.ScanEngine;
import com.terrascope.scan.job.ScanRun;
import com.terrascope.scan.net.LocalNetwork;
import com.terrascope.service.ScanException;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Runs the nmap installed on this computer and reports what its XML output says while it runs.
 *
 * <p>nmap reports a host only when it is done with it, so hosts arrive later than with the
 * built-in engine; progress follows nmap's own task progress. nmap is started with the argument
 * list of {@link NmapCommand}, never through a shell, and it and everything it started are ended
 * when the job is cancelled or takes longer than its hard limit.
 */
public final class NmapEngine implements ScanEngine {

    /** Starts nmap; replaced in tests. */
    @FunctionalInterface
    public interface Launcher {

        NmapProcess start(List<String> command, NmapXmlStreamParser parser, Consumer<NmapEvent> sink)
                throws IOException;
    }

    /** Four times the estimate, but at least half an hour and at most a day. */
    public static final Function<ScanPlan, Duration> DEFAULT_LIMIT = plan -> {
        Duration estimate = plan.estimatedDuration() == null ? Duration.ZERO : plan.estimatedDuration();
        Duration limit = estimate.multipliedBy(4);
        if (limit.compareTo(Duration.ofMinutes(30)) < 0) {
            return Duration.ofMinutes(30);
        }
        return limit.compareTo(Duration.ofDays(1)) > 0 ? Duration.ofDays(1) : limit;
    };

    private static final int MAX_WARNING_LINES = 20;
    private static final int MAX_LINE_CHARS = 300;

    private final Supplier<NmapSetup> setup;
    private final Runnable redetect;
    private final LocalNetwork network;
    private final Supplier<ReferenceData> referenceData;
    private final Clock clock;
    private final Launcher launcher;
    private final Function<ScanPlan, Duration> limit;

    /**
     * @param setup    the current detection; blocks only while a detection runs
     * @param redetect asks for a new detection, when nmap is gone from where it was found
     * @param limit    how long a run may take before nmap is ended
     */
    public NmapEngine(Supplier<NmapSetup> setup, Runnable redetect, LocalNetwork network,
                      Supplier<ReferenceData> referenceData, Clock clock, Launcher launcher,
                      Function<ScanPlan, Duration> limit) {
        this.setup = setup;
        this.redetect = redetect;
        this.network = network;
        this.referenceData = referenceData;
        this.clock = clock;
        this.launcher = launcher;
        this.limit = limit;
    }

    @Override
    public ScanEngineKind kind() {
        return ScanEngineKind.NMAP;
    }

    @Override
    public String version() {
        return setup.get().installation().map(NmapInstallation::label).orElse("Nmap");
    }

    @Override
    public void run(ScanRun run) throws ScanException, InterruptedException {
        PreparedScan scan = run.scan();
        NmapSetup current = setup.get();
        if (!current.stillInstalled()) {
            redetect.run();
            throw new ScanException(ScanException.Kind.ENGINE_UNAVAILABLE,
                    current.installation().isPresent() ? "Nmap is no longer where it was found."
                            : current.availability().title() + ".",
                    current.availability().advice().isEmpty()
                            ? "Check the Nmap path in Settings, or use the built-in engine."
                            : current.availability().advice());
        }
        NmapInstallation nmap = current.installation().orElseThrow();
        run.enter(ScanPhase.PREPARING, 0, 0.02, 0, "Starting " + nmap.label());
        Reporter reporter = new Reporter(run, scan, network.configuration().defaultGateway(), referenceData.get());
        List<String> command = NmapCommand.build(nmap.executable().toString(), scan.request(), scan.ports(),
                scan.targets(), scan.acceptedOptions());
        run.log("Running: " + String.join(" ", command));
        NmapProcess process;
        try {
            process = launcher.start(command, new NmapXmlStreamParser(clock), reporter::accept);
        } catch (IOException e) {
            redetect.run();
            throw new ScanException(ScanException.Kind.ENGINE_UNAVAILABLE,
                    "Nmap could not be started: " + clean(String.valueOf(e.getMessage())),
                    "Check that Nmap is still installed, or use the built-in engine.", e);
        }
        run.onCancel(process::cancel);
        NmapProcess.Outcome outcome;
        try {
            outcome = process.await(limit.apply(scan.plan()));
        } catch (InterruptedException e) {
            process.cancel();
            if (run.cancelled()) {
                return;
            }
            throw e;
        }
        conclude(run, outcome, reporter.wroteResults);
    }

    private void conclude(ScanRun run, NmapProcess.Outcome outcome, boolean wroteResults) throws ScanException {
        List<String> errorLines = lines(outcome.errorOutput());
        switch (outcome.ending()) {
            case COMPLETED -> {
                errorLines.forEach(line -> run.warning("Nmap: " + line));
                if (!wroteResults) {
                    throw new ScanException(ScanException.Kind.ENGINE_FAILED, "Nmap ended without writing a result.",
                            "Check the extra options, or use the built-in engine.");
                }
            }
            case CANCELLED -> {
            }
            case NEEDS_PRIVILEGES -> {
                errorLines.forEach(line -> run.log("Nmap: " + line));
                throw new ScanException(ScanException.Kind.NEEDS_ADMINISTRATOR,
                        "Nmap needs raw network access for this scan, which this Windows account does not have"
                                + firstOf(errorLines, ": "),
                        "Switch OS detection off and leave out -sS, -sU and --traceroute: the connect scan works"
                                + " without special rights. Or start TerraScope as administrator.");
            }
            case BAD_ARGUMENTS -> {
                errorLines.forEach(line -> run.log("Nmap: " + line));
                throw new ScanException(ScanException.Kind.ENGINE_FAILED,
                        "Nmap did not accept its command line" + firstOf(errorLines, ": "),
                        "Remove the extra Nmap options and try again.");
            }
            case FAILED -> {
                errorLines.forEach(line -> run.log("Nmap: " + line));
                String reported = outcome.errorMessage() != null && !outcome.errorMessage().isBlank()
                        ? ": " + clean(outcome.errorMessage())
                        : errorLines.isEmpty() ? " with exit code " + outcome.exitCode() : firstOf(errorLines, ": ");
                throw new ScanException(ScanException.Kind.ENGINE_FAILED, "Nmap stopped with an error" + reported,
                        "Check the targets and the extra options, or use the built-in engine.");
            }
            case TIMED_OUT -> throw new ScanException(ScanException.Kind.ENGINE_FAILED,
                    "Nmap did not finish in time and was stopped.",
                    "Scan fewer addresses or ports at a time. What was found until then has been kept.");
        }
    }

    private static List<String> lines(String text) {
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\\R")) {
            String cleaned = clean(line);
            if (!cleaned.isEmpty() && lines.size() < MAX_WARNING_LINES) {
                lines.add(cleaned);
            }
        }
        return lines;
    }

    private static String firstOf(List<String> lines, String prefix) {
        return lines.isEmpty() ? "." : prefix + lines.getFirst();
    }

    /** One line of printable text, without control characters or escape sequences. */
    static String clean(String text) {
        StringBuilder cleaned = new StringBuilder();
        for (int i = 0; i < text.length() && cleaned.length() < MAX_LINE_CHARS; i++) {
            char c = text.charAt(i);
            if (c == 0x1B) {
                i = skipEscape(text, i);
                continue;
            }
            int type = Character.getType(c);
            boolean invisible = Character.isISOControl(c) || type == Character.FORMAT || type == Character.SURROGATE;
            cleaned.append(invisible ? ' ' : c);
        }
        return cleaned.toString().replaceAll("\\s+", " ").trim();
    }

    /** The index of the last character of an ANSI escape sequence that starts at {@code start}. */
    private static int skipEscape(String text, int start) {
        if (start + 1 < text.length() && text.charAt(start + 1) == '[') {
            int end = start + 2;
            while (end < text.length() && (text.charAt(end) < 0x40 || text.charAt(end) > 0x7E)) {
                end++;
            }
            return end;
        }
        return start;
    }

    /** Turns nmap's events into reports of the job. Called on nmap's reader thread, in document order. */
    private static final class Reporter {

        private final ScanRun run;
        private final PreparedScan scan;
        private final ScanRequest request;
        private final String defaultGateway;
        private final ReferenceData data;
        private ScanPhase phase = ScanPhase.PREPARING;
        private long hostsReported;
        private volatile boolean wroteResults;

        Reporter(ScanRun run, PreparedScan scan, String defaultGateway, ReferenceData data) {
            this.run = run;
            this.scan = scan;
            this.request = scan.request();
            this.defaultGateway = defaultGateway;
            this.data = data;
        }

        void accept(NmapEvent event) {
            switch (event) {
                case NmapEvent.RunStarted started -> {
                    wroteResults = true;
                    run.log("Nmap " + clean(String.valueOf(started.version())) + " started.");
                }
                case NmapEvent.ScanInfo info -> run.log("Nmap scan type " + clean(String.valueOf(info.type())) + ", "
                        + info.portCount() + " " + clean(String.valueOf(info.protocol())) + " ports.");
                case NmapEvent.TaskBegin begin -> begin(clean(String.valueOf(begin.task())));
                case NmapEvent.TaskProgress progress -> {
                    if (phaseOf(clean(String.valueOf(progress.task()))) == phase) {
                        run.advanceTo(progress.percent() / 100.0);
                    }
                }
                case NmapEvent.TaskEnd end -> {
                    if (phaseOf(clean(String.valueOf(end.task()))) == phase) {
                        run.advanceTo(1.0);
                    }
                }
                case NmapEvent.HostHint hint -> report(hint.host());
                case NmapEvent.HostResult result -> {
                    report(result.host());
                    run.examined(++hostsReported);
                }
                case NmapEvent.RunFinished finished -> {
                    run.examined(Math.max(hostsReported, finished.hostsTotal()));
                    if (finished.summary() != null) {
                        run.log("Nmap: " + clean(finished.summary()));
                    }
                }
                case NmapEvent.Truncated truncated -> {
                    if (!run.cancelled() && truncated.sawRunStart()) {
                        run.warning("Nmap's output ended before it was complete, so the result may miss hosts ("
                                + clean(String.valueOf(truncated.reason())) + ").");
                    }
                }
            }
        }

        private void begin(String task) {
            ScanPhase next = phaseOf(task);
            if (next != phase) {
                phase = next;
                run.enter(next, fromFraction(next), toFraction(next), 0, "Nmap: " + task);
            }
            run.log("Nmap: " + task + " started.");
        }

        private ScanPhase phaseOf(String task) {
            String lower = task.toLowerCase(Locale.ROOT);
            if (lower.contains("ping") || lower.contains("arp") || lower.contains("dns resolution")) {
                return ScanPhase.DISCOVERING;
            }
            if (lower.contains("service scan") || lower.contains("nse") || lower.contains("script")
                    || lower.contains("os detection") || lower.contains("traceroute")) {
                return ScanPhase.DETECTING_SERVICES;
            }
            if (lower.contains("scan")) {
                return ScanPhase.SCANNING_PORTS;
            }
            return phase == ScanPhase.PREPARING ? ScanPhase.DISCOVERING : phase;
        }

        private double fromFraction(ScanPhase of) {
            return switch (of) {
                case DISCOVERING -> 0.02;
                case SCANNING_PORTS -> 0.20;
                case DETECTING_SERVICES -> 0.85;
                default -> 0.95;
            };
        }

        private double toFraction(ScanPhase of) {
            return switch (of) {
                case DISCOVERING -> request.scanPorts() ? 0.20 : 0.95;
                case SCANNING_PORTS -> request.detectServices() || request.detectOs() ? 0.85 : 0.95;
                default -> 0.95;
            };
        }

        private void report(Host found) {
            if (found.status() != Host.Status.UP && !scan.reportsSilentHosts()) {
                return;
            }
            Set<String> names = new LinkedHashSet<>(scan.targets().namesOf(found.address()));
            names.addAll(found.hostnames());
            String vendor = found.vendor() != null || found.mac() == null
                    ? found.vendor() : data.vendorOf(found.mac()).orElse(null);
            run.host(new Host(found.address(), found.addressType(), found.mac(), vendor, List.copyOf(names),
                    found.status(), found.statusReason(), found.rttMicros(), found.ports(), found.otherPorts(),
                    found.osGuesses(), found.address().equals(defaultGateway), "nmap", found.seenAt()));
        }
    }
}
