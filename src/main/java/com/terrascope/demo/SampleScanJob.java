package com.terrascope.demo;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.HostDiscovered;
import com.terrascope.core.Events.ScanFinished;
import com.terrascope.demo.SampleHosts.Stage;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanPhase;
import com.terrascope.model.scan.ScanProgress;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.service.ScanException;
import com.terrascope.service.ScanJob;
import com.terrascope.service.ScanListener;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * A simulated scan of the sample network that takes 8 to 12 seconds of sample time. It walks the
 * targets, reveals the sample devices as it reaches their addresses, then their ports, services
 * and operating-system guesses, reporting progress ten times per second. Everything runs as
 * tasks of the sample time, so listener calls never overlap. Thread-safe.
 */
final class SampleScanJob implements ScanJob {

    private static final Logger LOG = System.getLogger(SampleScanJob.class.getName());
    private static final Duration TICK = Duration.ofMillis(100);
    private static final double PREPARING = 0.4;
    private static final double FINISHING = 0.5;

    private final String id = UUID.randomUUID().toString();
    private final ScanRequest request;
    private final ScanPlanner.Planned planned;
    private final List<SampleDevice> visible;
    private final ScanListener listener;
    private final EventBus events;
    private final SampleTime time;
    private final Consumer<SampleScanJob> onFinished;
    private final Instant startedAt;
    private final double total;
    private final double discoverySeconds;
    private final double portSeconds;
    private final double serviceSeconds;
    private final boolean failsForRights;
    private final CompletableFuture<ScanResult> result = new CompletableFuture<>();
    private final Map<String, Instant> discovered = new LinkedHashMap<>();
    private final Map<String, Stage> stages = new LinkedHashMap<>();

    private volatile ScanState state = ScanState.RUNNING;
    private volatile ScanProgress progress = ScanProgress.starting();
    private volatile boolean cancelRequested;
    private SampleTime.Handle ticker;
    private ScanPhase announced;
    private double lastFraction;

    SampleScanJob(ScanRequest request, ScanPlanner.Planned planned, List<SampleDevice> devices, ScanListener listener,
                  EventBus events, SampleTime time, Consumer<SampleScanJob> onFinished) {
        this.request = request;
        this.planned = planned;
        this.visible = SampleScans.visible(devices, planned.targets(), 0);
        this.listener = listener == null ? new ScanListener() { } : listener;
        this.events = events;
        this.time = time;
        this.onFinished = onFinished;
        this.startedAt = time.now();
        this.failsForRights = ScanPlanner.needsAdministrator(request);
        double work = planned.plan().hostCount() * Math.max(1.0, planned.plan().portCount() / 100.0);
        this.total = 8 + 4 * Math.min(1, Math.log10(Math.max(1, work)) / 5);
        double body = total - PREPARING - FINISHING;
        double discovery = request.discoverHosts() ? 0.35 : 0.1;
        double ports = request.scanPorts() ? 0.45 : 0;
        double services = request.scanPorts() && request.detectServices() ? 0.2 : 0;
        double sum = discovery + ports + services;
        this.discoverySeconds = body * discovery / sum;
        this.portSeconds = body * ports / sum;
        this.serviceSeconds = body * services / sum;
    }

    /** Begins ticking; the first listener call comes one tick later. */
    void begin() {
        ticker = time.every(TICK, this::tick);
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public ScanRequest request() {
        return request;
    }

    @Override
    public ScanState state() {
        return state;
    }

    @Override
    public ScanProgress progress() {
        return progress;
    }

    @Override
    public void cancel() {
        cancelRequested = true;
    }

    @Override
    public CompletableFuture<ScanResult> result() {
        return result;
    }

    // Simulation -------------------------------------------------------------------------------

    private void tick() {
        if (state != ScanState.RUNNING) {
            return;
        }
        double elapsed = Duration.between(startedAt, time.now()).toNanos() / 1e9;
        if (cancelRequested) {
            call(() -> listener.onLog("Stopped on request after " + seconds(elapsed) + "."));
            finish(ScanState.CANCELLED, null, elapsed);
            return;
        }
        if (failsForRights && elapsed >= 1.2) {
            failForRights(elapsed);
            return;
        }
        double discoveryEnd = PREPARING + discoverySeconds;
        double portsEnd = discoveryEnd + portSeconds;
        double servicesEnd = portsEnd + serviceSeconds;
        ScanPhase phase;
        long done = 0;
        long of = 0;
        String message;
        if (elapsed < PREPARING) {
            phase = ScanPhase.PREPARING;
            message = "Preparing " + planned.plan().hostCount() + " address" + (planned.plan().hostCount() == 1 ? "" : "es");
        } else if (elapsed < discoveryEnd) {
            phase = ScanPhase.DISCOVERING;
            double share = (elapsed - PREPARING) / discoverySeconds;
            of = planned.plan().hostCount();
            done = Math.min(of, (long) Math.floor(share * of));
            discover(share);
            message = "Looking for hosts: " + done + " of " + of + " addresses";
        } else if (elapsed < portsEnd) {
            discover(1);
            phase = ScanPhase.SCANNING_PORTS;
            double share = (elapsed - discoveryEnd) / portSeconds;
            advance(Stage.PORTS, share);
            of = (long) discovered.size() * planned.plan().portCount();
            done = Math.min(of, (long) (share * of));
            message = current(share, "Scanning ports on ");
        } else if (elapsed < servicesEnd) {
            discover(1);
            advance(Stage.PORTS, 1);
            phase = ScanPhase.DETECTING_SERVICES;
            double share = (elapsed - portsEnd) / serviceSeconds;
            advance(Stage.SERVICES, share);
            of = openPorts(Stage.PORTS);
            done = Math.min(of, (long) (share * of));
            message = current(share, "Identifying services on ");
        } else if (elapsed < total) {
            discover(1);
            advance(Stage.PORTS, 1);
            advance(Stage.SERVICES, 1);
            phase = ScanPhase.FINISHING;
            advance(Stage.COMPLETE, 1);
            message = request.detectOs() ? "Comparing what was seen with known systems" : "Collecting the results";
        } else {
            discover(1);
            advance(Stage.PORTS, 1);
            advance(Stage.SERVICES, 1);
            advance(Stage.COMPLETE, 1);
            finish(ScanState.COMPLETED, null, elapsed);
            return;
        }
        announce(phase);
        double fraction = Math.max(lastFraction, Math.min(0.99, elapsed / total));
        lastFraction = fraction;
        ScanProgress next = new ScanProgress(phase, fraction, done, of, discovered.size(), planned.plan().hostCount(),
                openPorts(null), Duration.ofMillis(Math.round(elapsed * 1000)),
                Duration.ofMillis(Math.max(0, Math.round((total - elapsed) * 1000))), message);
        progress = next;
        call(() -> listener.onProgress(next));
    }

    /** Reveals the devices whose address the walk has reached. */
    private void discover(double share) {
        long count = planned.targets().count();
        for (SampleDevice device : visible) {
            if (discovered.containsKey(device.address())) {
                continue;
            }
            double position = (planned.targets().indexOf(device.address()) + 1) / (double) count;
            if (position > share) {
                continue;
            }
            Instant seenAt = time.now();
            discovered.put(device.address(), seenAt);
            stages.put(device.address(), Stage.DISCOVERED);
            Host host = host(device, Stage.DISCOVERED);
            events.publish(new HostDiscovered(id, host));
            call(() -> listener.onHost(host));
            call(() -> listener.onLog("Found " + describe(host) + " (" + host.statusReason() + ")"));
        }
    }

    /** Moves the discovered hosts to {@code stage}, one after the other as {@code share} grows. */
    private void advance(Stage stage, double share) {
        if (stage == Stage.PORTS && !request.scanPorts()) {
            return;
        }
        if (stage == Stage.SERVICES && !(request.scanPorts() && request.detectServices())) {
            return;
        }
        if (stage == Stage.COMPLETE && !request.detectOs()) {
            return;
        }
        List<SampleDevice> hosts = discoveredDevices();
        for (int i = 0; i < hosts.size(); i++) {
            SampleDevice device = hosts.get(i);
            if (stages.get(device.address()).compareTo(stage) >= 0 || (i + 1) / (double) hosts.size() > share) {
                continue;
            }
            stages.put(device.address(), stage);
            Host host = host(device, stage);
            call(() -> listener.onHost(host));
        }
    }

    private void announce(ScanPhase phase) {
        if (phase == announced) {
            return;
        }
        announced = phase;
        switch (phase) {
            case PREPARING -> {
                if (request.engine() == ScanEngineKind.NMAP) {
                    call(() -> listener.onLog("Starting " + SampleNetwork.NMAP_VERSION + " ( https://nmap.org ) at "
                            + DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm z", Locale.ENGLISH)
                            .withZone(ZoneId.systemDefault()).format(startedAt)));
                    call(() -> listener.onLog(String.join(" ", planned.plan().commandLine())));
                } else {
                    call(() -> listener.onLog("Built-in engine, " + (request.timing() == null ? "polite"
                            : request.timing().label().toLowerCase(Locale.ROOT))
                            + " timing: " + planned.plan().hostCount() + " addresses, "
                            + planned.plan().portCount() + " ports each"));
                }
                for (String warning : planned.plan().warnings()) {
                    if (!warning.equals(ScanPlanner.OS_NEEDS_ADMIN)) {
                        call(() -> listener.onWarning(warning));
                        call(() -> listener.onLog("Warning: " + warning));
                    }
                }
            }
            case DISCOVERING -> call(() -> listener.onLog(request.discoverHosts()
                    ? "Looking for hosts that answer" : "Treating every address as up (no host discovery)"));
            case SCANNING_PORTS -> call(() -> listener.onLog(discovered.size() + " host"
                    + (discovered.size() == 1 ? "" : "s") + " up. Scanning " + planned.plan().portCount() + " ports each."));
            case DETECTING_SERVICES -> call(() -> listener.onLog(openPorts(Stage.PORTS)
                    + " open ports. Reading banners and certificates."));
            case FINISHING -> call(() -> listener.onLog("Finishing"));
        }
    }

    private void failForRights(double elapsed) {
        String message = request.detectOs()
                ? "Nmap needs administrator rights for OS detection (-O) and stopped."
                : "Nmap needs administrator rights for the chosen scan type and stopped.";
        call(() -> listener.onLog("You requested a scan type which requires root privileges."));
        call(() -> listener.onLog("QUITTING!"));
        finish(ScanState.FAILED, new ScanException(ScanException.Kind.NEEDS_ADMINISTRATOR, message,
                "Start TerraScope as administrator, or turn OS detection off and scan again."), elapsed);
    }

    private void finish(ScanState outcome, ScanException problem, double elapsed) {
        if (state != ScanState.RUNNING) {
            return;
        }
        if (ticker != null) {
            ticker.cancel();
        }
        List<Host> hosts = new ArrayList<>();
        for (SampleDevice device : discoveredDevices()) {
            hosts.add(host(device, stages.get(device.address())));
        }
        long scanned = outcome == ScanState.COMPLETED ? planned.targets().count()
                : Math.min(planned.targets().count(), Math.round(planned.targets().count()
                * Math.min(1, Math.max(0, (elapsed - PREPARING) / Math.max(0.001, discoverySeconds)))));
        ScanResult finished = new ScanResult(id, request, outcome, startedAt, time.now(), hosts,
                FindingRules.findings(hosts), Math.max(scanned, hosts.size()),
                request.engine() == ScanEngineKind.NMAP ? SampleNetwork.NMAP_VERSION : SampleNetwork.BUILT_IN_VERSION,
                problem == null ? null : problem.getMessage());
        state = outcome;
        ScanProgress last = progress;
        progress = new ScanProgress(ScanPhase.FINISHING, outcome == ScanState.COMPLETED ? 1 : last.fraction(), 0, 0,
                hosts.size(), planned.plan().hostCount(), finished.openPorts(),
                Duration.ofMillis(Math.round(elapsed * 1000)), Duration.ZERO,
                switch (outcome) {
                    case COMPLETED -> "Done";
                    case CANCELLED -> "Stopped";
                    default -> "Failed";
                });
        if (outcome == ScanState.COMPLETED) {
            ScanProgress done = progress;
            call(() -> listener.onProgress(done));
            call(() -> listener.onLog("Done: " + finished.hostsUp() + " hosts up, " + finished.openPorts()
                    + " open ports, " + finished.findings().size() + " findings in " + seconds(elapsed) + "."));
        }
        onFinished.accept(this);
        events.publish(new ScanFinished(id, finished));
        if (problem != null) {
            call(() -> listener.onFailed(problem));
        }
        call(() -> listener.onFinished(finished));
        result.complete(finished);
    }

    // Helpers ----------------------------------------------------------------------------------

    private Host host(SampleDevice device, Stage stage) {
        return SampleHosts.host(device, request, planned.ports(), 0, discovered.get(device.address()), stage);
    }

    private List<SampleDevice> discoveredDevices() {
        return visible.stream().filter(device -> discovered.containsKey(device.address())).toList();
    }

    private int openPorts(Stage atLeast) {
        int open = 0;
        for (SampleDevice device : discoveredDevices()) {
            Stage stage = stages.get(device.address());
            if (atLeast == null || stage.compareTo(atLeast) >= 0) {
                open += host(device, stage).openPortCount();
            }
        }
        return open;
    }

    private String current(double share, String prefix) {
        List<SampleDevice> hosts = discoveredDevices();
        if (hosts.isEmpty()) {
            return prefix.trim().replace(" on", "") + " (no hosts up)";
        }
        int index = Math.min(hosts.size() - 1, (int) Math.floor(share * hosts.size()));
        return prefix + describe(host(hosts.get(index), Stage.DISCOVERED));
    }

    private static String describe(Host host) {
        return host.hostnames().isEmpty() ? host.address() : host.displayName() + " (" + host.address() + ")";
    }

    private static String seconds(double seconds) {
        return String.format(Locale.ROOT, "%.1f s", seconds);
    }

    private void call(Runnable listenerCall) {
        try {
            listenerCall.run();
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Scan listener failed", e);
        }
    }
}
