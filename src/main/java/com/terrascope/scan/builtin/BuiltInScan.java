package com.terrascope.scan.builtin;

import com.terrascope.core.Threads;
import com.terrascope.model.net.Neighbor;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ScanPhase;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ServiceInfo;
import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.scan.data.ReferenceData;
import com.terrascope.scan.job.ScanRun;
import com.terrascope.scan.names.ReverseDns;
import com.terrascope.scan.net.LocalNetwork;
import com.terrascope.scan.net.LocalNetworkReader;
import com.terrascope.scan.net.NeighborTable;
import com.terrascope.scan.os.OsHeuristics;
import com.terrascope.scan.os.TtlReader;
import com.terrascope.scan.probe.ServiceProber;
import com.terrascope.scan.probe.TlsInspector;
import com.terrascope.scan.spec.Addresses;
import com.terrascope.scan.spec.ResolvedTargets;

import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * One scan of the built-in engine: the steps of {@link BuiltInEngine}, run on the calling thread
 * with helpers on threads of its own. What is found is published while the scan runs, every
 * {@link #PUBLISH_INTERVAL} at most, and once more when the scan ends for whatever reason.
 */
final class BuiltInScan {

    static final Duration PUBLISH_INTERVAL = Duration.ofMillis(250);

    private static final double DISCOVERY_FROM = 0.02;
    private static final double PORTS_FROM = 0.20;
    private static final double SERVICES_FROM = 0.85;
    private static final double FINISHING_FROM = 0.95;

    private static final Duration NAME_LIMIT = Duration.ofMillis(1_500);
    private static final Duration NAMES_WAIT = Duration.ofSeconds(6);
    private static final int NAME_LOOKUPS_AT_ONCE = 4;
    private static final int TTL_READERS = 8;
    private static final ServiceTimeouts SERVICE_TIMEOUTS = new ServiceTimeouts(1_200, 2_500);

    private record ServiceTimeouts(int bannerWaitMillis, int answerMillis) {
    }

    private record OpenPort(HostRecord host, PortResult port) {
    }

    private final ScanRun run;
    private final ScanRequest request;
    private final ResolvedTargets targets;
    private final ScanPace pace;
    private final LocalNetwork network;
    private final ReferenceData data;
    private final ReverseDns reverseDns;
    private final Reachability reachability;
    private final TtlReader ttlReader;
    private final Clock clock;
    private final boolean lateRefusals;

    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<String, HostRecord> hosts = new ConcurrentHashMap<>();
    private final List<Future<?>> nameLookups = new ArrayList<>();
    private final Semaphore nameLookupSlots = new Semaphore(NAME_LOOKUPS_AT_ONCE);
    private final AtomicLong examined = new AtomicLong();
    private LocalNetworkReader.Snapshot configuration;

    BuiltInScan(ScanRun run, LocalNetwork network, ReferenceData data, ReverseDns reverseDns,
                Reachability reachability, TtlReader ttlReader, Clock clock, boolean lateRefusals) {
        this.run = run;
        this.request = run.scan().request();
        this.targets = run.scan().targets();
        this.pace = ScanPace.of(request.timing());
        this.network = network;
        this.data = data;
        this.reverseDns = reverseDns;
        this.reachability = reachability;
        this.ttlReader = ttlReader;
        this.clock = clock;
        this.lateRefusals = lateRefusals;
    }

    void execute() throws InterruptedException {
        run.onCancel(threads::shutdownNow);
        Future<?> publisher = threads.submit(this::publishRegularly);
        try {
            prepare();
            List<HostRecord> found = request.discoverHosts() ? discover() : takeEveryTarget();
            if (request.scanPorts() && !found.isEmpty() && !run.cancelled()) {
                scanPorts(found);
                if (!request.discoverHosts()) {
                    confirmByAnswers(found);
                    readNeighbors();
                }
                identifyServices(found);
            }
            if (!run.cancelled()) {
                finish();
            }
        } finally {
            publisher.cancel(true);
            publishChanged();
            threads.shutdownNow();
        }
    }

    private void prepare() {
        run.enter(ScanPhase.PREPARING, 0, DISCOVERY_FROM, 0, "Reading this computer's network settings");
        configuration = network.configuration();
        run.log(String.format(Locale.ROOT,
                "Built-in engine, %s timing: up to %d connections at once, %d per device, %d ms wait.",
                request.timing().label().toLowerCase(Locale.ROOT), pace.maxConnections(),
                pace.maxConnectionsPerHost(), pace.connectTimeoutMillis()));
    }

    // Discovery

    private List<HostRecord> discover() throws InterruptedException {
        long total = targets.count();
        run.enter(ScanPhase.DISCOVERING, DISCOVERY_FROM, request.scanPorts() ? PORTS_FROM : FINISHING_FROM, total,
                total == 1 ? "Looking for the device" : "Looking for devices at " + total + " addresses");
        ExecutorService lookers = Executors.newFixedThreadPool(
                (int) Math.min(pace.discoveryConcurrency(), total), Threads.daemon("terrascope-discovery-"));
        run.onCancel(lookers::shutdownNow);
        try {
            List<Future<?>> looks = new ArrayList<>();
            for (InetAddress address : targets.addresses()) {
                looks.add(lookers.submit(() -> lookFor(address)));
            }
            awaitAll(looks);
        } finally {
            lookers.shutdownNow();
        }
        readNeighbors();
        List<HostRecord> up = hosts.values().stream().filter(HostRecord::up)
                .sorted(Comparator.comparing(HostRecord::address, Addresses.BY_VALUE)).toList();
        run.log(up.isEmpty() ? "No device answered."
                : up.size() + (up.size() == 1 ? " device" : " devices") + " found.");
        return up;
    }

    private void lookFor(InetAddress address) {
        String text = Addresses.canonical(address);
        try {
            if (address.isLoopbackAddress() || configuration.ownAddresses().contains(text)) {
                HostRecord self = record(address);
                self.foundUp("localhost-response", 0, false);
                ownMac(text).ifPresent(mac -> self.hardware(mac, data.vendorOf(mac).orElse(null)));
                lookUpName(self);
                return;
            }
            Optional<Reachability.Answer> answer = reachability.echo(address, pace.echoTimeoutMillis());
            if (answer.isEmpty() && !Thread.currentThread().isInterrupted()) {
                answer = reachability.tcpPing(address, Reachability.TCP_PING_PORTS, pace.tcpPingTimeoutMillis());
            }
            if (answer.isPresent()) {
                HostRecord host = record(address);
                host.foundUp(answer.get().reason(), answer.get().micros(), false);
                lookUpName(host);
            } else if (run.scan().reportsSilentHosts()) {
                record(address).silent();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            run.probesDone(1);
            run.examined(examined.incrementAndGet());
        }
    }

    private Optional<String> ownMac(String address) {
        return configuration.adapters().stream()
                .filter(adapter -> address.equals(adapter.ipv4()) && adapter.mac() != null)
                .map(LocalNetworkReader.Adapter::mac)
                .findFirst();
    }

    /**
     * The neighbour table is read after the addresses were asked, because asking makes Windows
     * look for them: a device that answers neither ping nor connection attempts still answers
     * the address resolution, and so appears here. This is the evidence trusted most.
     */
    private void readNeighbors() {
        if (run.cancelled()) {
            return;
        }
        for (Neighbor neighbor : NeighborTable.unicastHosts(network.neighbors())) {
            if (!targets.contains(neighbor.address())) {
                continue;
            }
            boolean present = NeighborTable.provesPresence(neighbor);
            HostRecord known = hosts.get(neighbor.address());
            if (known == null && !present) {
                continue;
            }
            HostRecord host = known != null ? known
                    : record(Addresses.parseLiteral(neighbor.address()).orElseThrow());
            boolean newlyFound = !host.up();
            host.hardware(neighbor.mac(), data.vendorOf(neighbor.mac()).orElse(null));
            if (present) {
                host.foundUp("neighbor-table", -1, true);
            }
            if (newlyFound && host.up()) {
                lookUpName(host);
            }
        }
    }

    private List<HostRecord> takeEveryTarget() {
        List<HostRecord> all = new ArrayList<>();
        for (InetAddress address : targets.addresses()) {
            all.add(record(address));
        }
        run.log("Host discovery is off: every address is scanned.");
        return all;
    }

    /** Without discovery, a port that answered is what proves a host. */
    private void confirmByAnswers(List<HostRecord> scanned) {
        for (HostRecord host : scanned) {
            PortResult answering = host.firstAnsweringPort();
            if (answering != null) {
                host.foundUp("tcp-response:" + answering.port(), answering.latencyMicros(), false);
                lookUpName(host);
            } else {
                host.silent();
            }
        }
        run.examined(scanned.size());
    }

    private HostRecord record(InetAddress address) {
        String text = Addresses.canonical(address);
        return hosts.computeIfAbsent(text, key -> new HostRecord(address,
                text.equals(configuration.defaultGateway()), targets.namesOf(text)));
    }

    // Ports

    private void scanPorts(List<HostRecord> found) throws InterruptedException {
        int[] ports = run.scan().ports().ports();
        run.enter(ScanPhase.SCANNING_PORTS, PORTS_FROM, request.detectServices() ? SERVICES_FROM : FINISHING_FROM,
                (long) found.size() * ports.length,
                "Scanning " + countOf(ports.length, "port") + " on " + countOf(found.size(), "device"));
        AtomicLong notProbed = new AtomicLong();
        AtomicLong ambiguous = new AtomicLong();
        new ConnectScanner(pace, lateRefusals).scan(found, ports, threads, (host, result) -> {
            host.port(result);
            if (result.state() == PortState.UNKNOWN) {
                notProbed.incrementAndGet();
            } else if (result.state() == PortState.CLOSED_FILTERED) {
                ambiguous.incrementAndGet();
            }
            run.probesDone(1);
        });
        publishChanged();
        if (notProbed.get() > 0) {
            run.warning(countOf(notProbed.get(), "port") + " could not be probed because of a problem on this"
                    + " computer, not on the device. They are listed as unknown.");
        }
        if (ambiguous.get() > 0) {
            run.warning(countOf(ambiguous.get(), "port") + " did not answer within " + pace.connectTimeoutMillis()
                    + " ms. Windows reports a refused connection later than that, so they are listed as"
                    + " closed|filtered. The Polite timing waits long enough to tell the two apart.");
        }
    }

    // Services

    private void identifyServices(List<HostRecord> scanned) throws InterruptedException {
        List<OpenPort> open = new ArrayList<>();
        for (HostRecord host : scanned) {
            host.openPorts().forEach(port -> open.add(new OpenPort(host, port)));
        }
        if (open.isEmpty() || run.cancelled()) {
            return;
        }
        if (!request.detectServices()) {
            for (OpenPort found : open) {
                data.serviceName(found.port().port(), TransportProtocol.TCP)
                        .ifPresent(name -> found.host().service(found.port().port(), ServiceInfo.fromTable(name)));
            }
            return;
        }
        run.enter(ScanPhase.DETECTING_SERVICES, SERVICES_FROM, FINISHING_FROM, open.size(),
                "Asking " + countOf(open.size(), "open port") + " what runs on "
                        + (open.size() == 1 ? "it" : "them"));
        ServiceProber prober = new ServiceProber(
                new ServiceProber.Timeouts(pace.connectTimeoutMillis(), SERVICE_TIMEOUTS.bannerWaitMillis(),
                        SERVICE_TIMEOUTS.answerMillis()),
                new TlsInspector(clock),
                port -> data.serviceName(port, TransportProtocol.TCP).orElse(null));
        Semaphore slots = new Semaphore(pace.serviceProbes(), true);
        Map<HostRecord, Semaphore> hostSlots = scanned.stream()
                .collect(Collectors.toMap(host -> host, host -> new Semaphore(pace.serviceProbesPerHost(), true)));
        List<Future<?>> questions = new ArrayList<>();
        for (OpenPort found : open) {
            questions.add(threads.submit(() -> {
                ask(prober, found, hostSlots.get(found.host()), slots);
                return null;
            }));
        }
        awaitAll(questions);
    }

    private void ask(ServiceProber prober, OpenPort found, Semaphore hostSlots, Semaphore slots)
            throws InterruptedException {
        hostSlots.acquire();
        try {
            slots.acquire();
            try {
                HostRecord host = found.host();
                ServiceProber.Detection detection =
                        prober.probe(host.inetAddress(), found.port().port(), host.nameTyped());
                if (!Thread.currentThread().isInterrupted()) {
                    host.service(found.port().port(), detection.service());
                    run.log(host.address() + " " + found.port().label() + ": " + detection.service().describe()
                            + " (" + String.join("; ", detection.steps()) + ")");
                }
            } finally {
                slots.release();
            }
        } finally {
            hostSlots.release();
            run.probesDone(1);
        }
    }

    // Names, operating system, the end

    private void lookUpName(HostRecord host) {
        synchronized (nameLookups) {
            if (threads.isShutdown()) {
                return;
            }
            nameLookups.add(threads.submit(() -> {
                nameLookupSlots.acquire();
                try {
                    ReverseDns.Answer answer = reverseDns.resolve(host.inetAddress(), NAME_LIMIT);
                    if (answer.status() == ReverseDns.Status.RESOLVED) {
                        host.named(answer.name());
                    }
                } finally {
                    nameLookupSlots.release();
                }
                return null;
            }));
        }
    }

    private void finish() throws InterruptedException {
        run.enter(ScanPhase.FINISHING, FINISHING_FROM, 1.0, 0, "Looking up names");
        awaitNames();
        if (request.detectOs()) {
            guessOperatingSystems();
        }
        publishChanged();
    }

    /** Names are worth a short wait; a name service that does not answer is not worth a long one. */
    private void awaitNames() throws InterruptedException {
        List<Future<?>> lookups;
        synchronized (nameLookups) {
            lookups = List.copyOf(nameLookups);
        }
        long deadline = System.nanoTime() + NAMES_WAIT.toNanos();
        int unanswered = 0;
        for (Future<?> lookup : lookups) {
            try {
                lookup.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            } catch (TimeoutException e) {
                unanswered++;
            } catch (ExecutionException e) {
                if (e.getCause() instanceof InterruptedException) {
                    throw new InterruptedException("The scan was stopped");
                }
            }
        }
        if (unanswered > 0) {
            run.log("The names of " + countOf(unanswered, "device") + " were not looked up in time.");
        }
    }

    private void guessOperatingSystems() throws InterruptedException {
        List<HostRecord> up = hosts.values().stream().filter(HostRecord::up).toList();
        if (up.isEmpty()) {
            return;
        }
        ExecutorService readers = Executors.newFixedThreadPool(Math.min(TTL_READERS, up.size()),
                Threads.daemon("terrascope-ttl-"));
        run.onCancel(readers::shutdownNow);
        try {
            List<Future<?>> guesses = new ArrayList<>();
            for (HostRecord host : up) {
                guesses.add(readers.submit(() -> guessOperatingSystem(host)));
            }
            awaitAll(guesses);
        } finally {
            readers.shutdownNow();
        }
    }

    private void guessOperatingSystem(HostRecord host) {
        OptionalInt ttl = ttlReader.ttlOf(host.inetAddress(), pace.echoTimeoutMillis());
        List<PortResult> open = host.openPorts();
        Set<Integer> openNumbers = open.stream().map(PortResult::port).collect(Collectors.toSet());
        List<ServiceInfo> services = open.stream().map(PortResult::service).toList();
        host.osGuesses(OsHeuristics.guess(new OsHeuristics.Evidence(ttl.orElse(-1), openNumbers, services,
                host.vendor(), host.hostNames())));
    }

    // Publishing

    private Void publishRegularly() throws InterruptedException {
        while (!Thread.currentThread().isInterrupted()) {
            Thread.sleep(PUBLISH_INTERVAL);
            publishChanged();
        }
        return null;
    }

    /** One at a time, so that a newer snapshot of a host is never overtaken by an older one. */
    private synchronized void publishChanged() {
        List<HostRecord> changed = hosts.values().stream().filter(HostRecord::takeChanged)
                .sorted(Comparator.comparing(HostRecord::address, Addresses.BY_VALUE)).toList();
        for (HostRecord host : changed) {
            run.host(host.snapshot(clock.instant()));
        }
    }

    private static void awaitAll(List<Future<?>> tasks) throws InterruptedException {
        for (Future<?> task : tasks) {
            try {
                task.get();
            } catch (ExecutionException e) {
                if (e.getCause() instanceof InterruptedException) {
                    throw new InterruptedException("The scan was stopped");
                }
                throw new IllegalStateException("A step of the scan failed", e.getCause());
            } catch (java.util.concurrent.CancellationException e) {
                throw new InterruptedException("The scan was stopped");
            }
        }
    }

    private static String countOf(long count, String noun) {
        return String.format(Locale.ROOT, "%,d %s%s", count, noun, count == 1 ? "" : "s");
    }
}
