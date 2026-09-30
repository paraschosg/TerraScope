package com.terrascope.scan;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events;
import com.terrascope.core.Subscription;
import com.terrascope.core.Threads;
import com.terrascope.model.net.Neighbor;
import com.terrascope.model.scan.ScanPlan;
import com.terrascope.scan.builtin.BuiltInEngine;
import com.terrascope.scan.builtin.Reachability;
import com.terrascope.scan.builtin.SystemReachability;
import com.terrascope.scan.data.MacVendorDb;
import com.terrascope.scan.data.NmapServicesDb;
import com.terrascope.scan.data.ReferenceData;
import com.terrascope.scan.job.ScanJobs;
import com.terrascope.scan.names.HostNameLookup;
import com.terrascope.scan.names.ReverseDns;
import com.terrascope.scan.net.AdapterNames;
import com.terrascope.scan.net.LocalNetworkReader;
import com.terrascope.scan.net.NeighborTable;
import com.terrascope.scan.net.SystemNetworkInfoService;
import com.terrascope.scan.nmap.NmapDetector;
import com.terrascope.scan.nmap.NmapEngine;
import com.terrascope.scan.nmap.NmapInstallation;
import com.terrascope.scan.nmap.NmapLocator;
import com.terrascope.scan.nmap.NmapProcess;
import com.terrascope.scan.nmap.NmapSetup;
import com.terrascope.scan.os.EchoTtl;
import com.terrascope.scan.os.TtlReader;
import com.terrascope.service.AccountService;
import com.terrascope.service.NetworkInfoService;
import com.terrascope.service.ScanService;
import com.terrascope.service.SettingsService;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

/** The scan engines and what this computer knows about its network. */
public final class ScanModule implements AutoCloseable {

    private static final Logger LOG = System.getLogger(ScanModule.class.getName());

    private static final int REVERSE_DNS_WORKERS = 4;
    private static final Duration REVERSE_DNS_MEMORY = Duration.ofMinutes(10);
    private static final Duration CLOSE_PATIENCE = Duration.ofSeconds(5);

    /**
     * Everything the module reads from or does to the outside world. {@link #system()} is the
     * real one; tests replace parts.
     *
     * @param lateRefusals true on Windows, where a refused connection can be reported late
     */
    record Environment(
            Supplier<LocalNetworkReader.Snapshot> configuration,
            Supplier<List<Neighbor>> neighbors,
            Supplier<Map<Integer, String>> adapterNames,
            Reachability reachability,
            TtlReader ttlReader,
            NmapLocator nmapLocator,
            NmapEngine.Launcher nmapLauncher,
            Function<ScanPlan, Duration> nmapLimit,
            HostNameLookup.Resolver resolver,
            Function<InetAddress, String> reverseResolver,
            Clock clock,
            boolean lateRefusals) {

        static Environment system() {
            return new Environment(LocalNetworkReader::read, NeighborTable::read, AdapterNames::read,
                    new SystemReachability(), EchoTtl::of, NmapLocator.ofSystem(), NmapProcess::start,
                    NmapEngine.DEFAULT_LIMIT, name -> List.of(InetAddress.getAllByName(name)),
                    ReverseDns::systemName, Clock.systemUTC(), BuiltInEngine.onWindows());
        }
    }

    private final LocalScanService scans;
    private final SystemNetworkInfoService network;
    private final ScanJobs jobs;
    private final HostNameLookup names;
    private final ReverseDns reverseDns;
    private final List<Subscription> subscriptions;
    private final AtomicBoolean closed = new AtomicBoolean();

    private ScanModule(EventBus events, AccountService accounts, SettingsService settings, Environment environment) {
        AtomicReference<ReferenceData> referenceData = new AtomicReference<>(ReferenceData.builtIn());
        Supplier<ReferenceData> currentData = referenceData::get;
        NmapDetector nmap = new NmapDetector(environment.nmapLocator(), () -> settings.current().nmapPath(),
                Threads.io(), setup -> referenceData.set(referenceDataOf(setup)));
        network = new SystemNetworkInfoService(environment.configuration(), environment.neighbors(),
                environment.adapterNames(), currentData, Threads.io());
        names = new HostNameLookup(environment.resolver(), HostNameLookup.BUDGET, System::nanoTime);
        reverseDns = new ReverseDns(REVERSE_DNS_WORKERS, environment.reverseResolver(), REVERSE_DNS_MEMORY,
                System::nanoTime);
        jobs = new ScanJobs(events, environment.clock(), Threads.io(), Threads.timer());
        BuiltInEngine builtIn = new BuiltInEngine(network, currentData, reverseDns, environment.reachability(),
                environment.ttlReader(), environment.clock(), environment.lateRefusals());
        NmapEngine nmapEngine = new NmapEngine(nmap::current, nmap::redetect, network, currentData,
                environment.clock(), environment.nmapLauncher(), environment.nmapLimit());
        ScanPlanner planner = new ScanPlanner(currentData, names, nmap::current,
                () -> settings.current().defaultTiming(), environment.lateRefusals());
        scans = new LocalScanService(planner, jobs, builtIn, nmapEngine, nmap, accounts);
        subscriptions = List.of(
                events.subscribe(Events.SignedOut.class, signedOut -> jobs.cancelRunning()),
                events.subscribe(Events.SettingsChanged.class, changed -> nmap.follow(changed.settings().nmapPath())));
        nmap.redetect();
    }

    public static ScanModule create(EventBus events, AccountService accounts, SettingsService settings) {
        return new ScanModule(events, accounts, settings, Environment.system());
    }

    /** With parts of the outside world replaced. */
    static ScanModule create(EventBus events, AccountService accounts, SettingsService settings,
                             Environment environment) {
        return new ScanModule(events, accounts, settings, environment);
    }

    public ScanService scans() {
        return scans;
    }

    public NetworkInfoService network() {
        return network;
    }

    /** Cancels the running job, ends nmap and everything it started, stops resolver threads. Idempotent. */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        subscriptions.forEach(Subscription::close);
        jobs.close(CLOSE_PATIENCE);
        names.close();
        reverseDns.close();
    }

    /** nmap's data files, read in place; the built-in table for what cannot be read. */
    private static ReferenceData referenceDataOf(NmapSetup setup) {
        if (setup.installation().isEmpty()) {
            return ReferenceData.builtIn();
        }
        NmapInstallation installation = setup.installation().get();
        NmapServicesDb services = null;
        MacVendorDb vendors = null;
        try {
            services = NmapServicesDb.load(installation.servicesFile());
        } catch (IOException | RuntimeException e) {
            LOG.log(Level.INFO, "nmap-services cannot be read; the built-in port table is used", e);
        }
        try {
            vendors = MacVendorDb.load(installation.macPrefixesFile());
        } catch (IOException | RuntimeException e) {
            LOG.log(Level.INFO, "nmap-mac-prefixes cannot be read; hardware vendors stay unknown", e);
        }
        return services == null && vendors == null ? ReferenceData.builtIn() : ReferenceData.of(services, vendors);
    }
}
