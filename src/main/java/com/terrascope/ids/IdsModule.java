package com.terrascope.ids;

import com.terrascope.core.AppPaths;
import com.terrascope.ids.detect.ArpWatch;
import com.terrascope.ids.detect.BeaconWatch;
import com.terrascope.ids.detect.DhcpWatch;
import com.terrascope.ids.detect.DnsWatch;
import com.terrascope.ids.detect.ScanWatch;
import com.terrascope.ids.detect.Watcher;
import com.terrascope.ids.packet.Decoder;
import com.terrascope.ids.rules.Variables;
import com.terrascope.model.Availability;
import com.terrascope.model.capture.CaptureInterface;
import com.terrascope.model.capture.CaptureOptions;
import com.terrascope.model.capture.CaptureStopReason;
import com.terrascope.model.ids.Detector;
import com.terrascope.model.ids.IdsAlert;
import com.terrascope.model.ids.IdsStats;
import com.terrascope.model.ids.RuleSet;
import com.terrascope.model.net.LocalInterface;
import com.terrascope.model.net.NetworkContext;
import com.terrascope.service.CaptureException;
import com.terrascope.service.CaptureListener;
import com.terrascope.service.CaptureService;
import com.terrascope.service.CaptureSession;
import com.terrascope.service.IdsException;
import com.terrascope.service.IdsService;
import com.terrascope.service.NetworkInfoService;
import com.terrascope.service.PacketStore;

import java.io.IOException;
import java.lang.System.Logger.Level;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * The home intrusion detection system: runs its own capture session (live, or a file) through the
 * {@link CaptureService}, feeds every packet to an {@link IdsEngine}, and keeps the session's alerts.
 * Live sessions capture only the first {@link #SNAP_LENGTH} bytes of each packet and roll over to a
 * fresh capture every {@link #ROLL_OVER_PACKETS} packets, so memory and the working file stay
 * bounded however long it runs. It only listens.
 */
public final class IdsModule implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger(IdsModule.class.getName());
    static final int SNAP_LENGTH = 1024;
    static final long ROLL_OVER_PACKETS = 500_000;

    private final Service service;

    private IdsModule(CaptureService captures, NetworkInfoService network, Path folder, Clock clock,
                      Supplier<List<Watcher>> watchers) {
        this.service = new Service(captures, network, folder, clock, watchers);
    }

    /** The module on this computer; rules and settings in {@code <home>\ids}. Never throws. */
    public static IdsModule create(AppPaths paths, CaptureService captures, NetworkInfoService network) {
        return new IdsModule(captures, network, paths.home().resolve("ids"), Clock.systemUTC(), IdsModule::watchers);
    }

    /** With given parts; {@code folder} may be null to keep nothing on disk. For tests. */
    static IdsModule of(CaptureService captures, NetworkInfoService network, Path folder, Clock clock) {
        return new IdsModule(captures, network, folder, clock, IdsModule::watchers);
    }

    /** A fresh set of detectors: each session starts with empty memories. */
    static List<Watcher> watchers() {
        return List.of(new ArpWatch(), new DhcpWatch(), new ScanWatch(), new BeaconWatch(), new DnsWatch());
    }

    public IdsService ids() {
        return service;
    }

    @Override
    public void close() {
        service.current().ifPresent(IdsService.Session::stop);
    }

    private static final class Service implements IdsService {
        private final CaptureService captures;
        private final NetworkInfoService network;
        private final Clock clock;
        private final Supplier<List<Watcher>> watchers;
        private final RuleStore rules;
        private final Set<Long> mutedSids = ConcurrentHashMap.newKeySet();
        private volatile Session current;

        Service(CaptureService captures, NetworkInfoService network, Path folder, Clock clock,
                Supplier<List<Watcher>> watchers) {
            this.captures = Objects.requireNonNull(captures);
            this.network = Objects.requireNonNull(network);
            this.clock = clock;
            this.watchers = watchers;
            this.rules = new RuleStore(folder, Variables.defaults(localNetworks()));
        }

        private List<String> localNetworks() {
            List<String> out = new ArrayList<>();
            try {
                NetworkContext context = network.context();
                for (LocalInterface i : context.interfaces()) {
                    if (i.ipv4() != null && i.prefixLength() > 0 && !i.loopback()) {
                        String cidr = cidr(i.ipv4(), i.prefixLength());
                        if (cidr != null) {
                            out.add(cidr);
                        }
                    }
                }
            } catch (RuntimeException e) {
                LOG.log(Level.INFO, "Local networks unknown; HOME_NET is the private ranges: " + e.getMessage());
            }
            return out;
        }

        private Watcher.Context watchContext() {
            Set<String> local = new HashSet<>();
            String gateway = "";
            try {
                NetworkContext context = network.context();
                for (LocalInterface i : context.interfaces()) {
                    if (i.ipv4() != null) {
                        local.add(i.ipv4());
                    }
                }
                gateway = context.defaultGateway() == null ? "" : context.defaultGateway();
            } catch (RuntimeException e) {
                // Without network information every source counts as another device.
            }
            return new Watcher.Context(local, gateway);
        }

        @Override
        public Availability availability() {
            Availability capture = captures.availability();
            if (capture.available()) {
                return Availability.ready("Ready to watch");
            }
            return Availability.missing(capture.title(), capture.reason() + " Capture files can still be analysed.",
                    capture.advice());
        }

        @Override
        public List<CaptureInterface> interfaces() throws IdsException {
            try {
                return captures.interfaces();
            } catch (CaptureException e) {
                throw new IdsException(IdsException.Kind.CAPTURE_UNAVAILABLE, e.getMessage(), e.advice(), e);
            }
        }

        @Override
        public synchronized Session watch(String interfaceId, Listener listener) throws IdsException {
            requireIdle();
            CaptureInterface adapter = interfaces().stream().filter(i -> i.id().equals(interfaceId)).findFirst()
                    .orElseThrow(() -> new IdsException(IdsException.Kind.FAILED, "That network adapter is not there any more.",
                            "Choose another adapter."));
            rules.setVariables(Variables.defaults(localNetworks()));
            CaptureOptions options = new CaptureOptions(interfaceId, "", true, SNAP_LENGTH, ROLL_OVER_PACKETS, null);
            Session session = new Session(adapter.name(), true, adapter.loopback() ? Decoder.Link.LOOPBACK : Decoder.Link.AUTO,
                    listener, s -> captures.start(options, s));
            session.begin();
            current = session;
            return session;
        }

        @Override
        public synchronized Session analyze(Path file, Listener listener) throws IdsException {
            requireIdle();
            if (!Files.isRegularFile(file)) {
                throw new IdsException(IdsException.Kind.FAILED, "That file is not there.", "Choose another file.");
            }
            rules.setVariables(Variables.defaults(localNetworks()));
            Session session = new Session(Objects.requireNonNull(file.getFileName()).toString(), false, Decoder.Link.AUTO,
                    listener, s -> captures.open(file, s));
            session.begin();
            current = session;
            return session;
        }

        private void requireIdle() throws IdsException {
            Session running = current;
            if (running != null && running.running()) {
                throw new IdsException(IdsException.Kind.BUSY, "Intrusion detection is already running on "
                        + running.source + ".", "Stop it first.");
            }
        }

        @Override
        public Optional<IdsService.Session> current() {
            return Optional.ofNullable(current);
        }

        @Override
        public List<RuleSet> ruleSets() {
            return rules.sets();
        }

        @Override
        public RuleSet importRules(Path file) throws IdsException {
            try {
                return rules.importFile(file);
            } catch (IOException e) {
                throw new IdsException(IdsException.Kind.BAD_RULES, "The rules file could not be read.",
                        "Check that it is a plain-text Suricata .rules file.", e);
            } catch (IllegalArgumentException e) {
                throw new IdsException(IdsException.Kind.BAD_RULES, e.getMessage(),
                        "TerraScope reads Suricata rules; see the Rules tab for what it supports.");
            }
        }

        @Override
        public void setRuleSetEnabled(String id, boolean enabled) throws IdsException {
            try {
                rules.setEnabled(id, enabled);
            } catch (IllegalArgumentException e) {
                throw new IdsException(IdsException.Kind.FAILED, e.getMessage(), "");
            }
        }

        @Override
        public void removeRuleSet(String id) throws IdsException {
            try {
                rules.remove(id);
            } catch (IOException e) {
                throw new IdsException(IdsException.Kind.FAILED, "The rules file could not be removed.", "", e);
            } catch (IllegalArgumentException e) {
                throw new IdsException(IdsException.Kind.FAILED, e.getMessage(), "");
            }
        }

        @Override
        public List<Detector> detectors() {
            return watchers.get().stream()
                    .map(w -> new Detector(w.id(), w.name(), w.description(), rules.detectorEnabled(w.id()))).toList();
        }

        @Override
        public void setDetectorEnabled(String id, boolean enabled) {
            rules.setDetectorEnabled(id, enabled);
        }

        @Override
        public void mute(long sid, boolean muted) {
            if (muted) {
                mutedSids.add(sid);
            } else {
                mutedSids.remove(sid);
            }
        }

        @Override
        public boolean muted(long sid) {
            return mutedSids.contains(sid);
        }

        /** Opens a capture session for a session's listener. */
        private interface Opener {
            CaptureSession open(CaptureListener listener) throws CaptureException;
        }

        /** One run: its capture session(s), engine, worker thread and alerts. */
        private final class Session implements IdsService.Session {
            private final String source;
            private final boolean live;
            private final Decoder.Link link;
            private final Listener listener;
            private final Opener opener;
            private final Instant since;
            private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "terrascope-ids");
                t.setDaemon(true);
                return t;
            });
            private final IdsEngine engine;
            private final Map<String, IdsAlert> alerts = new ConcurrentHashMap<>();
            private final AtomicBoolean drainQueued = new AtomicBoolean();
            private volatile CaptureSession capture;
            private volatile boolean running = true;
            private volatile boolean finished;
            private int next;
            private long lastPackets;
            private long lastTick;
            private volatile double packetsPerSecond;

            Session(String source, boolean live, Decoder.Link link, Listener listener, Opener opener) {
                this.source = source;
                this.live = live;
                this.link = link;
                this.listener = Objects.requireNonNull(listener);
                this.opener = opener;
                this.since = clock.instant();
                Watcher.Context context = watchContext();
                this.engine = new IdsEngine(rules::index, watchers.get(), rules::detectorEnabled, mutedSids::contains,
                        () -> context, alert -> {
                    alerts.put(alert.key(), alert);
                    listener.alert(alert);
                });
            }

            void begin() throws IdsException {
                try {
                    capture = opener.open(captureListener());
                } catch (CaptureException e) {
                    worker.shutdownNow();
                    running = false;
                    finished = true;
                    throw new IdsException(IdsException.Kind.CAPTURE_UNAVAILABLE, e.getMessage(), e.advice(), e);
                }
                lastTick = System.nanoTime();
                worker.scheduleAtFixedRate(this::tick, 1, 1, TimeUnit.SECONDS);
            }

            /** Listens to one capture session; ignores calls from a session that was rolled over. */
            private CaptureListener captureListener() {
                CaptureListener[] self = new CaptureListener[1];
                self[0] = new CaptureListener() {
                    @Override
                    public void onPackets(int packetCount) {
                        if (drainQueued.compareAndSet(false, true)) {
                            worker.execute(() -> {
                                drainQueued.set(false);
                                drain();
                            });
                        }
                    }

                    @Override
                    public void onStopped(CaptureStopReason reason, CaptureException error) {
                        try {
                            worker.execute(() -> stopped(reason, error));
                        } catch (java.util.concurrent.RejectedExecutionException e) {
                            // The session already finished.
                        }
                    }
                };
                return self[0];
            }

            /** Inspects every packet the capture has that was not inspected yet. Worker thread. */
            private void drain() {
                CaptureSession s = capture;
                if (s == null || finished) {
                    return;
                }
                try {
                    PacketStore store = s.packets();
                    int size = store.size();
                    for (; next < size; next++) {
                        engine.inspect(store.bytes(next), store.timestampNanos(next), link);
                    }
                } catch (RuntimeException e) {
                    LOG.log(Level.WARNING, "Packet inspection failed", e);
                }
            }

            private void stopped(CaptureStopReason reason, CaptureException error) {
                drain();
                if (live && running && reason == CaptureStopReason.LIMIT_REACHED) {
                    CaptureSession old = capture;
                    try {
                        next = 0;
                        capture = opener.open(captureListener());
                        LOG.log(Level.INFO, "IDS rolled over to a fresh capture after " + engine.packets() + " packets");
                    } catch (CaptureException e) {
                        finish(new IdsException(IdsException.Kind.FAILED, "Watching stopped: " + e.getMessage(),
                                e.advice(), e));
                    } finally {
                        if (old != null) {
                            old.close();
                        }
                    }
                    return;
                }
                IdsException problem = error == null ? null
                        : new IdsException(IdsException.Kind.FAILED, error.getMessage(), error.advice(), error);
                finish(problem);
            }

            private void finish(IdsException problem) {
                if (finished) {
                    return;
                }
                finished = true;
                running = false;
                engine.flush();
                CaptureSession s = capture;
                if (s != null) {
                    s.close();
                }
                listener.stats(stats());
                listener.stopped(problem);
                worker.shutdown();
            }

            private void tick() {
                if (finished) {
                    return;
                }
                drain();
                engine.flush();
                long now = System.nanoTime();
                long packets = engine.packets();
                packetsPerSecond = (packets - lastPackets) / Math.max(1e-3, (now - lastTick) / 1e9);
                lastPackets = packets;
                lastTick = now;
                listener.stats(stats());
            }

            @Override
            public IdsStats stats() {
                return new IdsStats(source, live, running, since, engine.packets(), engine.bytes(), alerts.size(),
                        rules.index().size(), running ? packetsPerSecond : 0);
            }

            @Override
            public List<IdsAlert> alerts() {
                List<IdsAlert> list = new ArrayList<>(alerts.values());
                list.sort(Comparator.comparing(IdsAlert::lastSeen).reversed());
                return list;
            }

            @Override
            public boolean running() {
                return running;
            }

            @Override
            public void stop() {
                if (!running) {
                    return;
                }
                running = false;
                CaptureSession s = capture;
                if (s != null && s.running()) {
                    s.stop();
                } else {
                    try {
                        worker.execute(() -> finish(null));
                    } catch (java.util.concurrent.RejectedExecutionException e) {
                        // Already finished.
                    }
                }
            }
        }
    }

    /** "192.168.1.42", 24 → "192.168.1.0/24"; IPv6 kept as given with its prefix. */
    static String cidr(String address, int prefix) {
        if (address.contains(":")) {
            return address.replaceAll("%.*$", "") + "/" + prefix;
        }
        String[] parts = address.split("\\.");
        if (parts.length != 4 || prefix < 0 || prefix > 32) {
            return null;
        }
        long value = 0;
        try {
            for (String part : parts) {
                value = (value << 8) | Integer.parseInt(part);
            }
        } catch (NumberFormatException e) {
            return null;
        }
        long mask = prefix == 0 ? 0 : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
        long network = value & mask;
        return ((network >> 24) & 0xFF) + "." + ((network >> 16) & 0xFF) + "." + ((network >> 8) & 0xFF) + "."
                + (network & 0xFF) + "/" + prefix;
    }
}
