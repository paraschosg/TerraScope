package com.terrascope.processes;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.terrascope.model.Availability;
import com.terrascope.model.process.NetConnection;
import com.terrascope.model.process.PerformanceSample;
import com.terrascope.model.process.ProcessDetails;
import com.terrascope.model.process.ProcessFinding;
import com.terrascope.model.process.ProcessInfo;
import com.terrascope.model.process.ProcessSnapshot;
import com.terrascope.model.process.SignatureCheck;
import com.terrascope.service.ProcessException;
import com.terrascope.service.ProcessService;

import java.io.IOException;
import java.lang.System.Logger.Level;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Processes and performance on this computer, read straight from Windows (see {@link NativeProbe}),
 * sampled once a second while a monitor is open, with the {@link Analyzer}'s findings. Nothing is
 * stored and nothing is sent; {@link ProcessService#end} is the one action that changes anything.
 *
 * <p>{@link #processes()} is thread-safe.
 */
public final class ProcessModule implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger(ProcessModule.class.getName());

    /** Windows cannot run without these; ending one crashes or signs out the session. */
    static final Set<String> CRITICAL = Set.of("system", "registry", "memory compression", "secure system",
            "smss.exe", "csrss.exe", "wininit.exe", "winlogon.exe", "services.exe", "lsass.exe", "lsaiso.exe",
            "dwm.exe", "fontdrvhost.exe", "system idle process");

    private final Service service;

    private ProcessModule(Supplier<Probe> probes, Host host, Availability availability, Duration interval, long selfPid,
                          String windowsFolder) {
        this.service = new Service(probes, host, availability, interval, selfPid, windowsFolder);
    }

    /** The module on this computer. Never throws: without the Windows functions it reports itself unavailable. */
    public static ProcessModule create() {
        String windows = System.getenv().getOrDefault("SystemRoot", "C:\\Windows");
        try {
            WinApi api = WinApi.load();
            return new ProcessModule(() -> new NativeProbe(api), new NativeHost(api),
                    Availability.ready("Windows process counters"), ProcessService.INTERVAL,
                    ProcessHandle.current().pid(), windows);
        } catch (RuntimeException | UnsatisfiedLinkError e) {
            LOG.log(Level.INFO, "Process monitoring not available: " + e.getMessage());
            return new ProcessModule(() -> {
                throw new IllegalStateException("not available");
            }, null, Availability.missing("Processes cannot be read",
                    "The Windows functions that list processes are not available on this computer.",
                    "TerraScope needs Windows 10 or 11 for this screen."), ProcessService.INTERVAL, 0, windows);
        }
    }

    /** With given parts; for tests. */
    static ProcessModule of(Supplier<Probe> probes, Host host, Duration interval, long selfPid) {
        return new ProcessModule(probes, host, Availability.ready("Test"), interval, selfPid, "C:\\Windows");
    }

    public ProcessService processes() {
        return service;
    }

    @Override
    public void close() {
        service.closeAll();
    }

    private static final class Service implements ProcessService {
        private final Supplier<Probe> probes;
        private final Host host;
        private final Availability availability;
        private final Duration interval;
        private final long selfPid;
        private final String windowsFolder;
        private final java.util.Set<Sampler> running = java.util.concurrent.ConcurrentHashMap.newKeySet();

        Service(Supplier<Probe> probes, Host host, Availability availability, Duration interval, long selfPid,
                String windowsFolder) {
            this.probes = Objects.requireNonNull(probes);
            this.host = host;
            this.availability = availability;
            this.interval = interval;
            this.selfPid = selfPid;
            this.windowsFolder = windowsFolder;
        }

        @Override
        public Availability availability() {
            return availability;
        }

        @Override
        public Monitor monitor(Listener listener) throws ProcessException {
            Objects.requireNonNull(listener);
            requireAvailable();
            Probe probe;
            RawSample first;
            try {
                probe = probes.get();
                first = probe.read();
            } catch (RuntimeException e) {
                throw new ProcessException(ProcessException.Kind.FAILED, "The list of processes could not be read.",
                        "Try again. If it keeps happening, restart TerraScope.", e);
            }
            Sampler sampler = new Sampler(probe, first, listener);
            running.add(sampler);
            sampler.start();
            return sampler;
        }

        @Override
        public ProcessDetails details(long pid, Instant started) throws ProcessException {
            requireAvailable();
            RawProcess process = find(pid, started);
            RawSample.Image image = host.image(process.pid());
            List<NetConnection> sockets = host.sockets().stream().filter(s -> s.pid() == pid)
                    .sorted(Comparator.comparing((NetConnection s) -> !s.listening())
                            .thenComparing(NetConnection::protocol).thenComparingInt(NetConnection::localPort))
                    .toList();
            return new ProcessDetails(image.company(), image.product(), image.version(), sockets);
        }

        @Override
        public SignatureCheck signature(String path) throws ProcessException, InterruptedException {
            requireAvailable();
            if (path == null || path.isBlank() || !Files.isRegularFile(Path.of(path))) {
                throw new ProcessException(ProcessException.Kind.GONE, "The program file is not there any more.",
                        "It may have been moved or uninstalled.");
            }
            String json;
            try {
                json = host.signature(path);
            } catch (IOException e) {
                throw new ProcessException(ProcessException.Kind.FAILED, "Windows PowerShell could not be started to check the signature.",
                        "Try again in a moment.", e);
            }
            return parseSignature(json);
        }

        @Override
        public void end(long pid, Instant started) throws ProcessException {
            requireAvailable();
            if (pid == selfPid) {
                throw new ProcessException(ProcessException.Kind.PROTECTED, "TerraScope will not end itself.",
                        "Close TerraScope from its window instead.");
            }
            if (pid <= 4) {
                throw new ProcessException(ProcessException.Kind.PROTECTED,
                        "That process is Windows itself; ending it would crash Windows.", "");
            }
            RawProcess process = find(pid, started);
            if (CRITICAL.contains(process.name().toLowerCase(Locale.ROOT))) {
                throw new ProcessException(ProcessException.Kind.PROTECTED,
                        process.name() + " is part of Windows; ending it would crash or sign out Windows.",
                        "Restart the computer if Windows misbehaves.");
            }
            boolean ended;
            try {
                ended = host.terminate(pid);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ProcessException(ProcessException.Kind.FAILED, "Ending " + process.name() + " was interrupted.", "");
            }
            if (!ended) {
                throw new ProcessException(ProcessException.Kind.ACCESS_DENIED,
                        "Windows did not let TerraScope end " + process.name() + ".",
                        "It belongs to Windows or to another user. Start TerraScope as administrator to end it.");
            }
        }

        @Override
        public void showInExplorer(String path) throws ProcessException {
            requireAvailable();
            if (path == null || path.isBlank() || !Files.exists(Path.of(path))) {
                throw new ProcessException(ProcessException.Kind.GONE, "The program file is not there any more.",
                        "It may have been moved or uninstalled.");
            }
            try {
                host.showInExplorer(path);
            } catch (IOException e) {
                throw new ProcessException(ProcessException.Kind.FAILED, "File Explorer could not be opened.", "", e);
            }
        }

        private void requireAvailable() throws ProcessException {
            if (!availability.available() || host == null) {
                throw new ProcessException(ProcessException.Kind.NOT_AVAILABLE, availability.reason(), availability.advice());
            }
        }

        /** The process with this id that started at {@code started} (to the second); never a reused id. */
        private RawProcess find(long pid, Instant started) throws ProcessException {
            List<RawProcess> list;
            try {
                list = host.processes();
            } catch (RuntimeException e) {
                throw new ProcessException(ProcessException.Kind.FAILED, "The list of processes could not be read.",
                        "Try again.", e);
            }
            Optional<RawProcess> match = list.stream().filter(p -> p.pid() == pid)
                    .filter(p -> started == null || Math.abs(p.startedMillis() - started.toEpochMilli()) < 1_000)
                    .findFirst();
            return match.orElseThrow(() -> new ProcessException(ProcessException.Kind.GONE,
                    "That process has already ended.", "The list updates within a second."));
        }

        void closeAll() {
            for (Sampler sampler : List.copyOf(running)) {
                sampler.close();
            }
        }

        /** One monitor: reads every interval on its own thread. */
        private final class Sampler implements Monitor {
            private final Probe probe;
            private final Listener listener;
            private final Analyzer analyzer = new Analyzer(windowsFolder);
            private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread thread = new Thread(r, "terrascope-processes");
                thread.setDaemon(true);
                return thread;
            });
            private RawSample previous;
            private volatile Thread worker;
            private volatile boolean closed;

            Sampler(Probe probe, RawSample first, Listener listener) {
                this.probe = probe;
                this.previous = first;
                this.listener = listener;
            }

            void start() {
                executor.scheduleAtFixedRate(this::tick, interval.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS);
            }

            private void tick() {
                worker = Thread.currentThread();
                if (closed) {
                    return;
                }
                try {
                    RawSample current = probe.read();
                    PerformanceSample performance = RateMath.performance(previous, current);
                    List<ProcessInfo> processes = RateMath.processes(previous, current, selfPid);
                    List<ProcessFinding> findings = analyzer.update(performance, processes, current.sockets());
                    previous = current;
                    if (!closed) {
                        listener.snapshot(new ProcessSnapshot(current.at(), performance, processes, findings));
                    }
                } catch (RuntimeException e) {
                    LOG.log(Level.WARNING, "Process sampling failed", e);
                    if (!closed) {
                        listener.failed(new ProcessException(ProcessException.Kind.FAILED,
                                "Reading the processes stopped working.", "Go to another screen and back to start again.", e));
                    }
                    close();
                }
            }

            @Override
            public void close() {
                if (closed) {
                    return;
                }
                closed = true;
                running.remove(this);
                executor.shutdownNow();
                if (Thread.currentThread() != worker) {
                    try {
                        executor.awaitTermination(2, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                probe.close();
            }
        }
    }

    static SignatureCheck parseSignature(String json) {
        if (json == null || json.isBlank()) {
            return new SignatureCheck(SignatureCheck.Status.UNKNOWN, "");
        }
        try {
            JsonObject object = JsonParser.parseString(json).getAsJsonObject();
            String status = object.has("status") && !object.get("status").isJsonNull() ? object.get("status").getAsString() : "";
            String signer = object.has("signer") && !object.get("signer").isJsonNull() ? object.get("signer").getAsString() : "";
            SignatureCheck.Status verdict = switch (status) {
                case "Valid" -> SignatureCheck.Status.VALID;
                case "NotSigned" -> SignatureCheck.Status.NOT_SIGNED;
                case "HashMismatch", "NotTrusted", "Incompatible", "NotSupportedFileFormat" -> SignatureCheck.Status.INVALID;
                default -> SignatureCheck.Status.UNKNOWN;
            };
            return new SignatureCheck(verdict, verdict == SignatureCheck.Status.NOT_SIGNED ? "" : signer.strip());
        } catch (JsonParseException | IllegalStateException e) {
            return new SignatureCheck(SignatureCheck.Status.UNKNOWN, "");
        }
    }
}
