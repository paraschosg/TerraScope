package com.terrascope.scan;

import com.terrascope.model.Availability;
import com.terrascope.model.account.Session;
import com.terrascope.model.account.UserAccount;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanPlan;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.scan.builtin.BuiltInEngine;
import com.terrascope.scan.job.PreparedScan;
import com.terrascope.scan.job.ScanEngine;
import com.terrascope.scan.job.ScanJobs;
import com.terrascope.scan.nmap.NmapDetector;
import com.terrascope.scan.nmap.NmapSetup;
import com.terrascope.service.AccountService;
import com.terrascope.service.InvalidSpecException;
import com.terrascope.service.ScanException;
import com.terrascope.service.ScanJob;
import com.terrascope.service.ScanListener;
import com.terrascope.service.ScanService;

import java.util.List;
import java.util.Optional;

/**
 * The scan service of this computer: the built-in engine and the installed nmap, one job at a
 * time. Thread-safe.
 */
final class LocalScanService implements ScanService {

    private static final int PUBLIC_TARGETS_NAMED = 3;

    private final ScanPlanner planner;
    private final ScanJobs jobs;
    private final ScanEngine builtIn;
    private final ScanEngine nmapEngine;
    private final NmapDetector nmap;
    private final AccountService accounts;

    LocalScanService(ScanPlanner planner, ScanJobs jobs, ScanEngine builtIn, ScanEngine nmapEngine,
                     NmapDetector nmap, AccountService accounts) {
        this.planner = planner;
        this.jobs = jobs;
        this.builtIn = builtIn;
        this.nmapEngine = nmapEngine;
        this.nmap = nmap;
        this.accounts = accounts;
    }

    @Override
    public Availability availability(ScanEngineKind engine) {
        return engine == ScanEngineKind.NMAP ? nmap.current().availability() : Availability.ready(BuiltInEngine.VERSION);
    }

    @Override
    public List<ScanProfile> profiles() {
        return ScanProfile.builtIn();
    }

    @Override
    public ScanPlan plan(ScanRequest request) throws InvalidSpecException {
        return planner.prepare(request).plan();
    }

    @Override
    public ScanJob start(ScanRequest request, ScanListener listener) throws InvalidSpecException, ScanException {
        requireAcknowledged();
        jobs.requireIdle();
        PreparedScan scan = planner.prepare(request);
        ScanEngine engine = scan.request().engine() == ScanEngineKind.NMAP ? nmapEngine : builtIn;
        if (engine == nmapEngine) {
            requireNmap();
        }
        ScanPlan plan = scan.plan();
        if (plan.needsPublicConfirmation() && !request.publicTargetsConfirmed()) {
            throw new ScanException(ScanException.Kind.PUBLIC_TARGETS_NOT_CONFIRMED,
                    "The targets include addresses on the public internet: " + named(plan.publicTargets()) + ".",
                    "Scan them only if you own them or are allowed to test them, and confirm that you are.");
        }
        return jobs.start(scan, engine, listener);
    }

    @Override
    public Optional<ScanJob> running() {
        return jobs.running();
    }

    private void requireAcknowledged() throws ScanException {
        boolean acknowledged = accounts.current().map(Session::user)
                .map(UserAccount::authorizedUseAcknowledged).orElse(false);
        if (!acknowledged) {
            throw new ScanException(ScanException.Kind.NOT_ACKNOWLEDGED,
                    "Scanning is available once you have confirmed that you only scan networks you own or may test.",
                    "Sign in and confirm the notice about authorised use.");
        }
    }

    private void requireNmap() throws ScanException {
        NmapSetup setup = nmap.current();
        if (setup.stillInstalled()) {
            return;
        }
        if (setup.installation().isPresent()) {
            nmap.redetect();
            throw new ScanException(ScanException.Kind.ENGINE_UNAVAILABLE, "Nmap is no longer where it was found.",
                    "Check the Nmap path in Settings, or use the built-in engine.");
        }
        Availability missing = setup.availability();
        throw new ScanException(ScanException.Kind.ENGINE_UNAVAILABLE, missing.title() + ". " + missing.reason(),
                missing.advice());
    }

    private static String named(List<String> targets) {
        if (targets.size() <= PUBLIC_TARGETS_NAMED) {
            return String.join(", ", targets);
        }
        return String.join(", ", targets.subList(0, PUBLIC_TARGETS_NAMED)) + " and "
                + (targets.size() - PUBLIC_TARGETS_NAMED) + " more";
    }
}
